package com.autofarexpull;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * Passive per-server session recorder used by Hub Recovery 2.0.
 * It deliberately never records chat text, commands, passwords, or GUI text input.
 */
public final class HubSessionRecorder {
    private static final int MAGIC = 0x41465048; // AFPH
    private static final int FORMAT = 6;
    private static final int MAX_EVENTS = 120_000;
    private static final int MAX_REPLAY_WAIT_TICKS = 200;
    private static final int FRAME = 0, SLOT_CLICK = 1, ITEM_USE = 2, BLOCK_USE = 3, BLOCK_ATTACK = 4, SCREEN_CHANGE = 5, ENTITY_USE = 6, BUTTON_CLICK = 7;

    private static String activeServerKey;
    private static Path activeFile;
    private static boolean connected;
    private static boolean featureEnabled = true;
    private static boolean reconnectDecisionPending;
    private static boolean reconnectDecisionConsumed;
    private static boolean recoveryHandledForConnection;
    private static boolean recording;
    private static boolean recordingOverflow;
    private static boolean playback;
    private static boolean playbackFailed;
    private static boolean playbackFinished;
    private static String spawnDimension;
    private static int spawnX, spawnY, spawnZ;
    private static String hostDimension;
    private static double hostX, hostY, hostZ;
    private static final List<Event> events = new ArrayList<>();
    private static final List<Event> recordingEvents = new ArrayList<>();
    private static int recordTick;
    private static int playbackTick;
    private static int playbackIndex;
    private static int replayWaitTicks;
    private static int playbackEndWaitTicks;
    private static String lastDimension;
    private static String lastScreen = "none";

    private HubSessionRecorder() { }

    public static void tick(MinecraftClient mc, boolean hostRunning, boolean homeRecoveryActive, boolean enabled) {
        if (!enabled) {
            if (featureEnabled) {
                featureEnabled = false;
                recording = false;
                if (playback) stopPlayback(mc, true, "Hub Action Replay отключён в настройках; переключаюсь на Home Recovery.");
                releaseKeys(mc);
            }
        } else if (!featureEnabled) {
            featureEnabled = true;
            reconnectDecisionPending = true;
            reconnectDecisionConsumed = false;
            recoveryHandledForConnection = false;
            if (connected && !hostRunning) beginRecording();
        }

        if (mc == null || mc.player == null || mc.world == null || mc.getNetworkHandler() == null) {
            if (connected) {
                connected = false;
                reconnectDecisionPending = false;
                reconnectDecisionConsumed = false;
                stopPlayback(mc, false, "Соединение потеряно.");
            }
            return;
        }

        String serverKey = serverKey(mc);
        if (!serverKey.equals(activeServerKey)) {
            releaseKeys(mc);
            activeServerKey = serverKey;
            activeFile = routeFile(serverKey);
            connected = false;
            reconnectDecisionPending = true;
            reconnectDecisionConsumed = false;
            recoveryHandledForConnection = false;
            recording = false;
            playback = false;
            playbackFailed = false;
            playbackFinished = false;
            events.clear();
            recordingEvents.clear();
            recordTick = 0;
            loadProfile();
        }

        if (!connected) {
            connected = true;
            reconnectDecisionPending = true;
            reconnectDecisionConsumed = false;
            recoveryHandledForConnection = false;
            lastDimension = dimension(mc);
            if (spawnDimension == null) {
                saveSpawnAnchor(mc);
            }
            if (!hostRunning) beginRecording();
        }

        String currentDimension = dimension(mc);
        if (!playback && !homeRecoveryActive && lastDimension != null && !lastDimension.equals(currentDimension)) {
            reconnectDecisionPending = true;
            reconnectDecisionConsumed = false;
            recoveryHandledForConnection = false;
        }
        lastDimension = currentDimension;

        if (playback) {
            tickPlayback(mc);
            return;
        }

        if (recording && !hostRunning && !playbackFinished) recordFrame(mc);
    }

    /**
     * Called only after the Host socket has successfully bound. This ensures a failed
     * /afp host attempt does not discard the current training session.
     */
    public static void onHostStarting(MinecraftClient mc) {
        if (mc == null || mc.player == null || mc.world == null) return;
        if (!featureEnabled) {
            recording = false;
            recordingEvents.clear();
            events.clear();
            hostX = mc.player.getX(); hostY = mc.player.getY(); hostZ = mc.player.getZ();
            hostDimension = dimension(mc);
            saveProfile();
            return;
        }
        boolean wasRecording = recording;
        if (wasRecording && !recordingOverflow) recordFrame(mc);
        if (recordingOverflow) {
            recording = false;
            recordingEvents.clear();
            events.clear();
            hostX = mc.player.getX(); hostY = mc.player.getY(); hostZ = mc.player.getZ();
            hostDimension = dimension(mc);
            playbackFinished = false;
            saveProfile();
            notify(mc, "Hub Recovery: запись превысила лимит. Неполный маршрут удалён; при возвращении будет использован Home Recovery.", "red");
            return;
        }
        boolean sameSavedAnchor = hostDimension != null && hostDimension.equals(dimension(mc))
                && floor(hostX) == floor(mc.player.getX())
                && floor(hostY) == floor(mc.player.getY())
                && floor(hostZ) == floor(mc.player.getZ());
        boolean meaningfulNewRoute = hasMeaningfulRecordedRoute();
        recording = false;
        // A reconnect that already placed Farex on the saved Host Anchor can produce
        // a one-frame "recording". Never let that overwrite the previously trained route.
        if (meaningfulNewRoute || events.isEmpty() || !sameSavedAnchor) {
            events.clear();
            events.addAll(recordingEvents);
        }
        recordingEvents.clear();
        hostX = mc.player.getX();
        hostY = mc.player.getY();
        hostZ = mc.player.getZ();
        hostDimension = dimension(mc);
        playbackFinished = false;
        saveProfile();
        notify(mc, "Hub Recovery: маршрут обучения сохранён (" + events.size() + " событий).", "green");
    }

    public static boolean reconnectDecisionPending() {
        return reconnectDecisionPending && !reconnectDecisionConsumed;
    }

    /**
     * Returns: 0 = ordinary watchdog flow, 1 = already at Host anchor, 2 = replay started,
     * 3 = non-Hub dimension/position; caller should use Home Recovery.
     */
    public static int evaluateReconnect(MinecraftClient mc) {
        if (!reconnectDecisionPending()) return playback ? 2 : 0;
        reconnectDecisionConsumed = true;
        reconnectDecisionPending = false;
        if (mc == null || mc.player == null || mc.world == null || hostDimension == null) return 0;

        BlockPos current = mc.player.getBlockPos();
        boolean sameHostDimension = hostDimension.equals(dimension(mc));
        boolean atHost = sameHostDimension
                && current.getX() == floor(hostX) && current.getY() == floor(hostY) && current.getZ() == floor(hostZ);
        if (atHost) {
            recoveryHandledForConnection = true;
            playback = false;
            recording = false;
            playbackFinished = true;
            releaseKeys(mc);
            notify(mc, "Hub Recovery: Farex уже на последней точке Host. Восстановление не требуется.", "green");
            return 1;
        }

        // HUB is identified by the original server spawn coordinates after a dimension
        // transition away from the saved Host dimension, not by command names or GUI text.
        if (!sameHostDimension && spawnDimension != null && spawnDimension.equals(dimension(mc)) && isSpawnPosition(current)) {
            recoveryHandledForConnection = true;
            if (!featureEnabled) {
                notify(mc, "Hub Recovery: точка HUB распознана, но запись/повтор маршрута отключены. Перехожу к Home Recovery.", "yellow");
                return 3;
            }
            if (events.isEmpty()) {
                notify(mc, "Hub Recovery: точка HUB распознана, но сохранённого маршрута нет. Перехожу к Home Recovery.", "yellow");
                return 3;
            }
            beginPlayback(mc);
            return 2;
        }

        if (!sameHostDimension) {
            recoveryHandledForConnection = true;
            notify(mc, "Hub Recovery: измерение изменилось, но координаты не совпали с точкой HUB. Использую Home Recovery.", "yellow");
            return 3;
        }
        return 0;
    }

    public static Vec3d hostPosition() {
        return hostDimension == null ? null : new Vec3d(hostX, hostY, hostZ);
    }

    public static String hostDimension() { return hostDimension; }

    public static boolean isPlaybackActive() { return playback; }

    public static boolean legacyRecoverySuppressed() { return recoveryHandledForConnection || playback; }

    public static boolean hasHostAnchor() { return hostDimension != null; }

    public static void suppressLegacyRecoveryForConnection() { recoveryHandledForConnection = true; }

    public static boolean playbackFailed() { return playbackFailed; }

    public static boolean consumePlaybackFailure() {
        boolean failed = playbackFailed;
        playbackFailed = false;
        return failed;
    }

    public static void recordButtonClick(int syncId, int buttonId) {
        if (!recording || playback) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null
                || mc.player.currentScreenHandler.syncId != syncId) return;
        Event event = actionEvent(BUTTON_CLICK, mc);
        event.screen = screenName(mc);
        event.screenTitle = screenTitle(mc);
        event.handler = mc.player.currentScreenHandler.getClass().getName();
        event.button = buttonId;
        addEvent(event);
    }

    public static void recordSlotClick(int syncId, int slotId, int button, SlotActionType action, PlayerEntity player) {
        if (!recording || playback || player == null || slotId < 0 || slotId >= player.currentScreenHandler.slots.size()
                || player.currentScreenHandler.syncId != syncId) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || !mc.player.getUuid().equals(player.getUuid())) return;
        ItemStack stack = player.currentScreenHandler.getSlot(slotId).getStack();
        Event event = actionEvent(SLOT_CLICK, mc);
        event.screen = screenName(mc);
        event.screenTitle = screenTitle(mc);
        event.handler = player.currentScreenHandler.getClass().getName();
        event.slot = slotId;
        event.button = button;
        event.action = action.name();
        event.item = itemId(stack);
        event.itemData = stackSignature(stack);
        event.count = stack.getCount();
        // New route files never persist user-defined item display text; the component
        // fingerprint below validates the stack without storing its readable name.
        ItemStack cursor = player.currentScreenHandler.getCursorStack();
        event.cursorItem = itemId(cursor);
        event.cursorData = stackSignature(cursor);
        event.cursorCount = cursor.getCount();
        addEvent(event);
    }

    public static Capture beginEntityUse(Entity entity, Hand hand, Vec3d hitPosition,
                                         PlayerEntity player, boolean atLocation) {
        if (!recording || playback || entity == null || hand == null || player == null) return null;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null
                || !mc.player.getUuid().equals(player.getUuid())) return null;
        Event event = actionEvent(ENTITY_USE, mc);
        Vec3d entityPos = entity.getEntityPos();
        event.x = entityPos.x; event.y = entityPos.y; event.z = entityPos.z;
        Vec3d hit = hitPosition == null ? entityPos : hitPosition;
        event.hitX = hit.x - entityPos.x; event.hitY = hit.y - entityPos.y; event.hitZ = hit.z - entityPos.z;
        event.block = Registries.ENTITY_TYPE.getId(entity.getType()).toString();
        event.hand = hand.name();
        event.item = itemId(player.getStackInHand(hand));
        event.itemData = stackSignature(player.getStackInHand(hand));
        event.button = atLocation ? 1 : 0;
        return new Capture(event);
    }

    public static Capture beginBlockAttack(BlockPos pos, Direction direction, PlayerEntity player) {
        if (!recording || playback || player == null || pos == null || direction == null) return null;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null
                || !mc.player.getUuid().equals(player.getUuid())) return null;
        Event event = actionEvent(BLOCK_ATTACK, mc);
        event.x = pos.getX(); event.y = pos.getY(); event.z = pos.getZ();
        event.face = direction.name();
        event.block = Registries.BLOCK.getId(mc.world.getBlockState(pos).getBlock()).toString();
        event.item = itemId(player.getMainHandStack());
        event.itemData = stackSignature(player.getMainHandStack());
        return new Capture(event);
    }

    public static Capture beginItemUse(Hand hand, PlayerEntity player) {
        if (!recording || playback || player == null || hand == null) return null;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || !mc.player.getUuid().equals(player.getUuid())) return null;
        Event event = actionEvent(ITEM_USE, mc);
        event.hand = hand.name();
        event.item = itemId(player.getStackInHand(hand));
        event.itemData = stackSignature(player.getStackInHand(hand));
        return new Capture(event);
    }

    public static Capture beginBlockUse(Hand hand, BlockHitResult hit, PlayerEntity player) {
        if (!recording || playback || player == null || hit == null || hand == null) return null;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null
                || !mc.player.getUuid().equals(player.getUuid())) return null;
        Event event = actionEvent(BLOCK_USE, mc);
        event.hand = hand.name();
        BlockPos pos = hit.getBlockPos();
        event.x = pos.getX(); event.y = pos.getY(); event.z = pos.getZ();
        Vec3d point = hit.getPos();
        event.hitX = point.x; event.hitY = point.y; event.hitZ = point.z;
        event.face = hit.getSide().name();
        event.block = Registries.BLOCK.getId(mc.world.getBlockState(pos).getBlock()).toString();
        event.item = itemId(player.getStackInHand(hand));
        event.itemData = stackSignature(player.getStackInHand(hand));
        return new Capture(event);
    }

    public static void finishCapture(Capture capture, boolean accepted) {
        if (capture != null && accepted && recording && !playback) addEvent(capture.event);
    }

    private static void beginRecording() {
        if (!featureEnabled || playback || recording) return;
        recordingEvents.clear();
        recordTick = 0;
        recordingOverflow = false;
        playbackFinished = false;
        recording = true;
        lastScreen = "none|";
    }

    private static void saveSpawnAnchor(MinecraftClient mc) {
        BlockPos pos = mc.player.getBlockPos();
        spawnX = pos.getX(); spawnY = pos.getY(); spawnZ = pos.getZ();
        spawnDimension = dimension(mc);
        saveProfile();
        notify(mc, "Hub Recovery: первая точка появления на сервере сохранена.", "aqua");
    }

    private static boolean isSpawnPosition(BlockPos pos) {
        return spawnDimension != null && pos.getX() == spawnX && pos.getY() == spawnY && pos.getZ() == spawnZ;
    }

    private static void recordFrame(MinecraftClient mc) {
        if (recordingEvents.size() >= MAX_EVENTS) {
            recording = false;
            recordingOverflow = true;
            notify(mc, "Hub Recovery: лимит записи достигнут. Неполный маршрут не будет сохранён.", "red");
            return;
        }
        ClientPlayerEntity player = mc.player;
        Event frame = new Event();
        frame.type = FRAME;
        frame.tick = recordTick++;
        frame.mask = movementMask(mc);
        frame.yaw = player.getYaw();
        frame.pitch = player.getPitch();
        frame.x = player.getX(); frame.y = player.getY(); frame.z = player.getZ();
        frame.dimension = dimension(mc);
        frame.slot = player.getInventory().getSelectedSlot();
        frame.item = itemId(player.getMainHandStack());
        frame.itemData = stackSignature(player.getMainHandStack());
        frame.count = player.getMainHandStack().getCount();
        frame.offhandItem = itemId(player.getOffHandStack());
        frame.offhandData = stackSignature(player.getOffHandStack());
        frame.offhandCount = player.getOffHandStack().getCount();
        String currentScreen = screenName(mc);
        String currentScreenIdentity = currentScreen + "|" + screenTitle(mc);
        if (!currentScreenIdentity.equals(lastScreen)) {
            Event screenEvent = actionEvent(SCREEN_CHANGE, mc);
            screenEvent.screen = currentScreen;
            screenEvent.screenTitle = screenTitle(mc);
            int separator = lastScreen.indexOf('|');
            screenEvent.previousScreen = separator < 0 ? lastScreen : lastScreen.substring(0, separator);
            screenEvent.previousScreenTitle = separator < 0 ? "" : lastScreen.substring(separator + 1);
            screenEvent.handler = player.currentScreenHandler.getClass().getName();
            recordingEvents.add(screenEvent);
            lastScreen = currentScreenIdentity;
        }
        recordingEvents.add(frame);
    }

    private static Event actionEvent(int type, MinecraftClient mc) {
        Event event = new Event();
        event.type = type;
        event.tick = Math.max(0, recordTick - 1);
        event.yaw = mc.player.getYaw();
        event.pitch = mc.player.getPitch();
        event.dimension = dimension(mc);
        return event;
    }

    private static void addEvent(Event event) {
        if (!recording || recordingOverflow) return;
        if (recordingEvents.size() < MAX_EVENTS) {
            recordingEvents.add(event);
        } else {
            recording = false;
            recordingOverflow = true;
            notify(MinecraftClient.getInstance(), "Hub Recovery: лимит записи достигнут. Неполный маршрут не будет сохранён.", "red");
        }
    }

    private static void beginPlayback(MinecraftClient mc) {
        recording = false;
        playback = true;
        playbackFailed = false;
        playbackFinished = false;
        playbackTick = 0;
        playbackIndex = 0;
        replayWaitTicks = 0;
        playbackEndWaitTicks = 0;
        lastDimension = dimension(mc);
        releaseKeys(mc);
        notify(mc, "Hub Recovery: точка HUB подтверждена. Воспроизвожу записанные действия...", "aqua");
    }

    private static void tickPlayback(MinecraftClient mc) {
        if (mc == null || mc.player == null || mc.world == null || mc.interactionManager == null) {
            stopPlayback(mc, true, "Мир или взаимодействие недоступны; воспроизведение остановлено.");
            return;
        }
        if (playbackIndex >= events.size()) {
            BlockPos hostBlock = new BlockPos(floor(hostX), floor(hostY), floor(hostZ));
            boolean reached = hostDimension != null && hostDimension.equals(dimension(mc))
                    && mc.player.getBlockPos().equals(hostBlock);
            if (reached) {
                stopPlayback(mc, false, "Hub Recovery: Host Anchor достигнут. Воспроизведение завершено.");
            } else if (++playbackEndWaitTicks > 200) {
                stopPlayback(mc, true, "Маршрут закончился, но Host Anchor не достигнут за 10 секунд. Нужен Home Recovery.");
            }
            // Keep the final movement state active briefly so Farex can settle onto
            // the Host Anchor, but never keep mining after the recorded route ends.
            mc.options.attackKey.setPressed(false);
            return;
        }

        boolean appliedFrame = false;
        while (playbackIndex < events.size() && events.get(playbackIndex).tick <= playbackTick) {
            Event event = events.get(playbackIndex);
            if (event.type == FRAME) {
                if (!applyFrame(mc, event)) { releaseKeys(mc); return; }
                appliedFrame = true;
            } else if (!applyAction(mc, event)) {
                if (++replayWaitTicks > MAX_REPLAY_WAIT_TICKS)
                    stopPlayback(mc, true, "Ожидаемое меню или предмет не появился. Воспроизведение безопасно остановлено.");
                else releaseKeys(mc);
                return;
            }
            playbackIndex++;
        }
        if (!appliedFrame && playbackIndex < events.size()) {
            // A missing frame can only occur in a malformed/old route.
            if (++replayWaitTicks > MAX_REPLAY_WAIT_TICKS)
                stopPlayback(mc, true, "В маршруте отсутствует следующий кадр движения.");
        } else {
            replayWaitTicks = 0;
        }
        playbackTick++;
    }

    private static boolean applyFrame(MinecraftClient mc, Event event) {
        if (event.dimension != null && !event.dimension.equals(dimension(mc))) {
            if (++replayWaitTicks > MAX_REPLAY_WAIT_TICKS) {
                stopPlayback(mc, true, "Измерение не совпало с записанным этапом маршрута.");
            }
            return false;
        }
        // Server tick jitter and menu latency can shift the live position slightly.
        // Keep periodic sanity checks, but tolerate ordinary drift instead of aborting
        // a valid route after a small timing difference.
        if (event.tick > 20 && event.tick % 40 == 0) {
            double dx = mc.player.getX() - event.x;
            double dy = mc.player.getY() - event.y;
            double dz = mc.player.getZ() - event.z;
            if (dx * dx + dy * dy + dz * dz > 144.0) {
                stopPlayback(mc, true, "Farex слишком далеко отклонился от контрольной точки маршрута (более 12 блоков).");
                return false;
            }
        }
        mc.player.setYaw(event.yaw);
        mc.player.setPitch(event.pitch);
        if (event.slot >= 0 && event.slot <= 8) {
            mc.player.getInventory().setSelectedSlot(event.slot);
            ItemStack held = mc.player.getMainHandStack();
            if (!event.item.equals(itemId(held))
                    || (!event.itemData.isEmpty() && !event.itemData.equals(stackSignature(held)))) {
                if (++replayWaitTicks > MAX_REPLAY_WAIT_TICKS)
                    stopPlayback(mc, true, "Предмет в выбранном слоте не совпал с записью.");
                return false;
            }
        }
        ItemStack offhand = mc.player.getOffHandStack();
        if (!event.offhandItem.equals(itemId(offhand))
                || (!event.offhandData.isEmpty() && !event.offhandData.equals(stackSignature(offhand)))) {
            if (++replayWaitTicks > MAX_REPLAY_WAIT_TICKS)
                stopPlayback(mc, true, "Предмет во второй руке не совпал с записью.");
            return false;
        }
        setMovementMask(mc, event.mask);
        return true;
    }

    private static boolean applyAction(MinecraftClient mc, Event event) {
        if (event.dimension != null && !event.dimension.equals(dimension(mc))) return false;
        if (event.type == BUTTON_CLICK) {
            String screen = mc.currentScreen == null || mc.currentScreen instanceof ChatScreen
                    ? "none" : mc.currentScreen.getClass().getName();
            if (!event.screen.equals(screen) || !event.handler.equals(mc.player.currentScreenHandler.getClass().getName())
                    || (!event.screenTitle.isEmpty() && !event.screenTitle.equals(screenTitle(mc)))) return false;
            mc.interactionManager.clickButton(mc.player.currentScreenHandler.syncId, event.button);
            return true;
        }
        if (event.type == SLOT_CLICK) {
            String screen = mc.currentScreen == null || mc.currentScreen instanceof ChatScreen
                    ? "none" : mc.currentScreen.getClass().getName();
            if (!event.screen.equals(screen) || !event.handler.equals(mc.player.currentScreenHandler.getClass().getName())
                    || (!event.screenTitle.isEmpty() && !event.screenTitle.equals(screenTitle(mc)))) return false;
            if (event.slot < 0 || event.slot >= mc.player.currentScreenHandler.slots.size()) return false;
            ItemStack stack = mc.player.currentScreenHandler.getSlot(event.slot).getStack();
            if (!event.item.equals(itemId(stack))
                    || (event.itemData.isEmpty() && !event.label.equals(stack.isEmpty() ? "" : stack.getName().getString()))
                    || (!event.itemData.isEmpty() && !event.itemData.equals(stackSignature(stack)))) return false;
            ItemStack cursor = mc.player.currentScreenHandler.getCursorStack();
            if (!event.cursorItem.equals(itemId(cursor))
                    || (event.cursorData.isEmpty() && !event.cursorLabel.equals(cursor.isEmpty() ? "" : cursor.getName().getString()))
                    || (!event.cursorData.isEmpty() && !event.cursorData.equals(stackSignature(cursor)))) return false;
            SlotActionType action;
            try { action = SlotActionType.valueOf(event.action); }
            catch (Exception ignored) { return false; }
            mc.interactionManager.clickSlot(mc.player.currentScreenHandler.syncId, event.slot,
                    event.button, action, mc.player);
            return true;
        }
        if (event.type == ITEM_USE) {
            Hand hand;
            try { hand = Hand.valueOf(event.hand); }
            catch (Exception ignored) { return false; }
            if (!event.item.equals(itemId(mc.player.getStackInHand(hand)))
                    || (!event.itemData.isEmpty() && !event.itemData.equals(stackSignature(mc.player.getStackInHand(hand))))) return false;
            mc.interactionManager.interactItem(mc.player, hand);
            return true;
        }
        if (event.type == ENTITY_USE) {
            Hand hand;
            try { hand = Hand.valueOf(event.hand); } catch (Exception ignored) { return false; }
            if (!event.item.equals(itemId(mc.player.getStackInHand(hand)))
                    || (!event.itemData.isEmpty() && !event.itemData.equals(stackSignature(mc.player.getStackInHand(hand))))) return false;
            Vec3d recordedPos = new Vec3d(event.x, event.y, event.z);
            Entity target = null;
            double bestDistance = 16.0;
            for (Entity candidate : mc.world.getEntities()) {
                if (candidate.getUuid().equals(mc.player.getUuid())) continue;
                if (!Registries.ENTITY_TYPE.getId(candidate.getType()).toString().equals(event.block)) continue;
                double distance = candidate.getEntityPos().squaredDistanceTo(recordedPos);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    target = candidate;
                }
            }
            if (target == null) return false;
            if (event.button == 1) {
                mc.interactionManager.interactEntityAtLocation(mc.player, target,
                        new EntityHitResult(target, target.getEntityPos().add(event.hitX, event.hitY, event.hitZ)), hand);
            } else {
                mc.interactionManager.interactEntity(mc.player, target, hand);
            }
            return true;
        }
        if (event.type == BLOCK_ATTACK) {
            Direction face;
            try { face = Direction.valueOf(event.face); } catch (Exception ignored) { return false; }
            BlockPos pos = new BlockPos((int) event.x, (int) event.y, (int) event.z);
            if (!Registries.BLOCK.getId(mc.world.getBlockState(pos).getBlock()).toString().equals(event.block)) return false;
            if (!event.itemData.isEmpty()
                    && (!event.item.equals(itemId(mc.player.getMainHandStack()))
                    || !event.itemData.equals(stackSignature(mc.player.getMainHandStack())))) return false;
            mc.interactionManager.attackBlock(pos, face);
            return true;
        }
        if (event.type == SCREEN_CHANGE) {
            String current = screenName(mc);
            if (!event.previousScreen.isEmpty()
                    && (!event.previousScreen.equals(current)
                    || (!event.previousScreenTitle.isEmpty()
                    && !event.previousScreenTitle.equals(screenTitle(mc))))) return false;
            if ("none".equals(event.screen) && !"none".equals(current)) {
                if (mc.currentScreen instanceof HandledScreen<?>
                        && mc.player.currentScreenHandler != mc.player.playerScreenHandler)
                    mc.player.closeHandledScreen();
                mc.setScreen(null);
                return true;
            }
            if (event.screen.equals(InventoryScreen.class.getName()) && "none".equals(current)) {
                mc.setScreen(new InventoryScreen(mc.player));
                return true;
            }
            return event.screen.equals(current)
                    && (event.screenTitle.isEmpty() || event.screenTitle.equals(screenTitle(mc)))
                    && (event.handler.isEmpty() || event.handler.equals(mc.player.currentScreenHandler.getClass().getName()));
        }
        if (event.type == BLOCK_USE) {
            Hand hand;
            Direction face;
            try { hand = Hand.valueOf(event.hand); face = Direction.valueOf(event.face); }
            catch (Exception ignored) { return false; }
            BlockPos pos = new BlockPos((int) event.x, (int) event.y, (int) event.z);
            if (!Registries.BLOCK.getId(mc.world.getBlockState(pos).getBlock()).toString().equals(event.block)) return false;
            if (!event.item.equals(itemId(mc.player.getStackInHand(hand)))
                    || (!event.itemData.isEmpty() && !event.itemData.equals(stackSignature(mc.player.getStackInHand(hand))))) return false;
            BlockHitResult hit = new BlockHitResult(new Vec3d(event.hitX, event.hitY, event.hitZ), face, pos, false);
            mc.interactionManager.interactBlock(mc.player, hand, hit);
            return true;
        }
        return false;
    }

    private static void stopPlayback(MinecraftClient mc, boolean failed, String message) {
        if (!playback && !failed) return;
        playback = false;
        playbackFailed = failed;
        playbackFinished = !failed;
        releaseKeys(mc);
        if (mc != null) notify(mc, message, failed ? "yellow" : "green");
    }

    private static void releaseKeys(MinecraftClient mc) {
        if (mc == null || mc.options == null) return;
        mc.options.forwardKey.setPressed(false);
        mc.options.backKey.setPressed(false);
        mc.options.leftKey.setPressed(false);
        mc.options.rightKey.setPressed(false);
        mc.options.jumpKey.setPressed(false);
        mc.options.sneakKey.setPressed(false);
        mc.options.sprintKey.setPressed(false);
        mc.options.attackKey.setPressed(false);
        mc.options.useKey.setPressed(false);
    }

    private static int movementMask(MinecraftClient mc) {
        int mask = 0;
        if (mc.options.forwardKey.isPressed()) mask |= 1;
        if (mc.options.backKey.isPressed()) mask |= 2;
        if (mc.options.leftKey.isPressed()) mask |= 4;
        if (mc.options.rightKey.isPressed()) mask |= 8;
        if (mc.options.jumpKey.isPressed()) mask |= 16;
        if (mc.options.sneakKey.isPressed()) mask |= 32;
        if (mc.options.sprintKey.isPressed() || mc.player.isSprinting()) mask |= 64;
        if (mc.options.attackKey.isPressed()) mask |= 128;
        if (mc.options.useKey.isPressed()) mask |= 256;
        return mask;
    }

    private static void setMovementMask(MinecraftClient mc, int mask) {
        mc.options.forwardKey.setPressed((mask & 1) != 0);
        mc.options.backKey.setPressed((mask & 2) != 0);
        mc.options.leftKey.setPressed((mask & 4) != 0);
        mc.options.rightKey.setPressed((mask & 8) != 0);
        mc.options.jumpKey.setPressed((mask & 16) != 0);
        mc.options.sneakKey.setPressed((mask & 32) != 0);
        mc.options.sprintKey.setPressed((mask & 64) != 0);
        mc.options.attackKey.setPressed((mask & 128) != 0);
        mc.options.useKey.setPressed((mask & 256) != 0);
    }

    private static String itemId(ItemStack stack) {
        return stack == null || stack.isEmpty() ? "minecraft:air"
                : Registries.ITEM.getId(stack.getItem()).toString();
    }

    private static String dimension(MinecraftClient mc) {
        return mc.world == null ? "unknown" : mc.world.getRegistryKey().getValue().toString();
    }

    private static String serverKey(MinecraftClient mc) {
        if (mc.isInSingleplayer()) return "singleplayer";
        if (mc.getCurrentServerEntry() == null || mc.getCurrentServerEntry().address == null) return "unknown-server";
        return mc.getCurrentServerEntry().address.trim().toLowerCase(Locale.ROOT);
    }

    private static Path routeFile(String serverKey) {
        String hash;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(serverKey.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            hash = HexFormat.of().formatHex(digest).substring(0, 24);
        } catch (Exception e) {
            hash = Integer.toHexString(serverKey.hashCode());
        }
        return FabricLoader.getInstance().getConfigDir().resolve("autofarexpull")
                .resolve("hub-routes").resolve(hash + ".afph");
    }

    private static void loadProfile() {
        spawnDimension = null;
        hostDimension = null;
        events.clear();
        if (activeFile == null || !Files.isRegularFile(activeFile)) return;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(activeFile)))) {
            if (in.readInt() != MAGIC) return;
            int format = in.readInt();
            if (format < 4 || format > FORMAT) return;
            spawnDimension = in.readUTF();
            spawnX = in.readInt(); spawnY = in.readInt(); spawnZ = in.readInt();
            String loadedHostDimension = in.readUTF();
            hostDimension = loadedHostDimension.isBlank() ? null : loadedHostDimension;
            hostX = in.readDouble(); hostY = in.readDouble(); hostZ = in.readDouble();
            int count = in.readInt();
            if (count < 0 || count > MAX_EVENTS) throw new IOException("invalid event count");
            for (int i = 0; i < count; i++) events.add(readEvent(in, format));
        } catch (Exception e) {
            events.clear();
            hostDimension = null;
            spawnDimension = null;
            notify(MinecraftClient.getInstance(), "Hub Recovery: сохранённый маршрут повреждён; запись начнётся заново.", "red");
        }
    }

    private static void saveProfile() {
        if (activeFile == null || spawnDimension == null) return;
        try {
            Files.createDirectories(activeFile.getParent());
            Path temp = activeFile.resolveSibling(activeFile.getFileName() + ".tmp");
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                out.writeInt(MAGIC); out.writeInt(FORMAT);
                out.writeUTF(spawnDimension);
                out.writeInt(spawnX); out.writeInt(spawnY); out.writeInt(spawnZ);
                out.writeUTF(hostDimension == null ? "" : hostDimension);
                out.writeDouble(hostX); out.writeDouble(hostY); out.writeDouble(hostZ);
                out.writeInt(events.size());
                for (Event event : events) writeEvent(out, event);
            }
            try { Files.move(temp, activeFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException ignored) { Files.move(temp, activeFile, StandardCopyOption.REPLACE_EXISTING); }
        } catch (Exception e) {
            notify(MinecraftClient.getInstance(), "Hub Recovery: не удалось сохранить маршрут: " + e.getMessage(), "red");
        }
    }

    private static void writeEvent(DataOutputStream out, Event e) throws IOException {
        out.writeByte(e.type); out.writeInt(e.tick); out.writeInt(e.mask);
        out.writeFloat(e.yaw); out.writeFloat(e.pitch);
        out.writeDouble(e.x); out.writeDouble(e.y); out.writeDouble(e.z);
        out.writeUTF(n(e.dimension)); out.writeUTF(n(e.screen)); out.writeUTF(n(e.handler)); out.writeUTF(n(e.label));
        out.writeUTF(n(e.cursorItem)); out.writeInt(e.cursorCount); out.writeUTF(n(e.cursorLabel));
        out.writeInt(e.slot); out.writeInt(e.button); out.writeUTF(n(e.action));
        out.writeUTF(n(e.item)); out.writeInt(e.count); out.writeUTF(n(e.offhandItem)); out.writeInt(e.offhandCount); out.writeUTF(n(e.hand));
        out.writeUTF(n(e.face)); out.writeUTF(n(e.block));
        out.writeDouble(e.hitX); out.writeDouble(e.hitY); out.writeDouble(e.hitZ);
        out.writeUTF(n(e.itemData)); out.writeUTF(n(e.offhandData));
        out.writeUTF(n(e.cursorData)); out.writeUTF(n(e.screenTitle));
        out.writeUTF(n(e.previousScreen)); out.writeUTF(n(e.previousScreenTitle));
    }

    private static Event readEvent(DataInputStream in, int format) throws IOException {
        Event e = new Event();
        e.type = in.readByte(); e.tick = in.readInt(); e.mask = in.readInt();
        e.yaw = in.readFloat(); e.pitch = in.readFloat();
        e.x = in.readDouble(); e.y = in.readDouble(); e.z = in.readDouble();
        e.dimension = in.readUTF(); e.screen = in.readUTF(); e.handler = in.readUTF(); e.label = in.readUTF();
        e.cursorItem = in.readUTF(); e.cursorCount = in.readInt(); e.cursorLabel = in.readUTF();
        e.slot = in.readInt(); e.button = in.readInt(); e.action = in.readUTF();
        e.item = in.readUTF(); e.count = in.readInt(); e.offhandItem = in.readUTF(); e.offhandCount = in.readInt(); e.hand = in.readUTF();
        e.face = in.readUTF(); e.block = in.readUTF();
        e.hitX = in.readDouble(); e.hitY = in.readDouble(); e.hitZ = in.readDouble();
        if (format >= 5) {
            e.itemData = in.readUTF(); e.offhandData = in.readUTF();
            e.cursorData = in.readUTF(); e.screenTitle = in.readUTF();
        }
        if (format >= 6) {
            e.previousScreen = in.readUTF(); e.previousScreenTitle = in.readUTF();
        }
        return e;
    }

    private static String n(String value) { return value == null ? "" : value; }

    private static String screenName(MinecraftClient mc) {
        return mc == null || mc.currentScreen == null || mc.currentScreen instanceof ChatScreen
                ? "none" : mc.currentScreen.getClass().getName();
    }

    private static String screenTitle(MinecraftClient mc) {
        return mc == null || mc.currentScreen == null || mc.currentScreen instanceof ChatScreen
                ? "" : mc.currentScreen.getTitle().getString();
    }

    private static String stackSignature(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "minecraft:air";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(stack.getComponents().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ignored) {
            return stack.getComponents().toString();
        }
    }

    private static boolean hasMeaningfulRecordedRoute() {
        Event firstFrame = null;
        int frames = 0;
        double maxDistanceFromStartSquared = 0.0;
        boolean crossedDimension = false;
        for (Event event : recordingEvents) {
            if (event.type != FRAME) continue;
            frames++;
            if (firstFrame == null) {
                firstFrame = event;
                continue;
            }
            if (!java.util.Objects.equals(firstFrame.dimension, event.dimension)) crossedDimension = true;
            double dx = event.x - firstFrame.x;
            double dy = event.y - firstFrame.y;
            double dz = event.z - firstFrame.z;
            maxDistanceFromStartSquared = Math.max(maxDistanceFromStartSquared, dx * dx + dy * dy + dz * dz);
        }
        if (firstFrame == null || frames < 2 || spawnDimension == null
                || !spawnDimension.equals(firstFrame.dimension)) return false;
        double sx = firstFrame.x - (spawnX + 0.5);
        double sy = firstFrame.y - spawnY;
        double sz = firstFrame.z - (spawnZ + 0.5);
        boolean beganAtHubSpawn = sx * sx + sy * sy + sz * sz <= 4.0;
        return beganAtHubSpawn && (crossedDimension || maxDistanceFromStartSquared >= 1.0);
    }

    private static int floor(double value) { return (int) Math.floor(value); }

    private static void notify(MinecraftClient mc, String message, String color) {
        if (mc == null) return;
        mc.execute(() -> {
            if (mc.player != null) mc.player.sendMessage(net.minecraft.text.Text.literal("[AFP] " + message)
                    .styled(style -> style.withColor(net.minecraft.util.Formatting.byName(color))), false);
        });
    }

    public static final class Capture {
        private final Event event;
        private Capture(Event event) { this.event = event; }
    }

    private static final class Event {
        int type, tick, mask, slot = -1, button, count, cursorCount, offhandCount;
        float yaw, pitch;
        double x, y, z, hitX, hitY, hitZ;
        String dimension = "", screen = "", screenTitle = "", handler = "", label = "";
        String cursorItem = "minecraft:air", cursorData = "", cursorLabel = "", action = "";
        String item = "minecraft:air", itemData = "", offhandData = "";
        String previousScreen = "", previousScreenTitle = "";
        String hand = "", face = "", block = "", offhandItem = "minecraft:air";
    }
}
