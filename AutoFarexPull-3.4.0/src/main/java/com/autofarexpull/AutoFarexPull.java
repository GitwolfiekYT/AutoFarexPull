package com.autofarexpull;

import com.autofarexpull.mixin.HandledScreenAccessor;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.block.BlockState;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.PlayerSkinDrawer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ServerInfo;
import net.minecraft.client.network.ServerAddress;
import net.minecraft.network.packet.c2s.play.RequestCommandCompletionsC2SPacket;
import com.mojang.brigadier.suggestion.Suggestions;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.client.gui.screen.DisconnectedScreen;
import net.minecraft.client.gui.screen.multiplayer.ConnectScreen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.gui.screen.option.AccessibilityOptionsScreen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.EditBoxWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Style;
import net.minecraft.util.Hand;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.Direction;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.RaycastContext;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.InterfaceAddress;
import java.net.Inet4Address;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.CompletionStage;

/**
 * AutoFarexPull All-In-One. Networking is entirely inside the Fabric client.
 * Host exposes both direct LAN TCP and an optional outbound WebSocket relay connection.
 */
public final class AutoFarexPull implements ClientModInitializer {
    private static final String TAG = "[AFP] ";
    private static final int PORT = 25586;
    private static final int DISCOVERY_PORT = 25587;
    private static final long AUTO_COOLDOWN_NANOS = 4_000_000_000L;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final AtomicBoolean HOST_RUNNING = new AtomicBoolean(false);
    private static final Map<String, ClientPeer> PEERS = new ConcurrentHashMap<>();
    private static final Map<String, SquadStatusEntry> SQUAD_LAST_KNOWN = new ConcurrentHashMap<>();
    private static final Map<String, SquadStatusEntry> SQUAD_VIEW = new ConcurrentHashMap<>();
    private static final List<String> incomingRescueHistory = Collections.synchronizedList(new ArrayList<>());
    private static volatile long lastRescueHistorySyncAt;
    private static volatile boolean rescueHistorySyncInProgress;
    private static final Queue<RescueRequest> RESCUE_QUEUE = new ConcurrentLinkedQueue<>();
    // Opaque authenticated AFP 4.x host-to-host events delivered by Relay v2.
    private static final Queue<String> RELAY_GLOBAL_EVENTS = new ConcurrentLinkedQueue<>();
    private static final Map<String, Long> RELAY_GLOBAL_EVENT_SEEN = new ConcurrentHashMap<>();
    private static final Map<String, PearlObserverQuery> PEARL_OBSERVER_QUERIES = new ConcurrentHashMap<>();
    private static final Map<String, Long> lastPearlObserverQueryAt = new ConcurrentHashMap<>();
    private static long lastPearlObserverQueryGlobalAt;
    private static volatile String localLogin;
    private static volatile ServerSocket hostServer;
    private static volatile String localPassword;
    private static volatile String connectedName;
    private static volatile LineConnection clientConnection;
    private static volatile boolean clientSessionAuthenticated;
    private static final Map<String, ClientHostSession> CLIENT_HOST_SESSIONS = new ConcurrentHashMap<>();
    private static final Map<String, Set<String>> CLIENT_HOST_SUBSCRIPTIONS = new ConcurrentHashMap<>();
    private static volatile String activeClientSessionId;
    // Set by the Host from accepted rescue request until that rescue/healing sequence ends.
    // Prevents a low-health Client from queuing another ESCAPE while the first is in progress.
    private static volatile boolean remoteRescueHold;
    private static volatile String relayBaseUrl = "https://autofarexpull.onrender.com";
    private static volatile String relayRoomCode;
    private static volatile String relayOwnerToken;
    private static volatile RelayHostTransport relayHostTransport;
    private static volatile String hostRelayRoom;
    private static volatile BlockPos localStasis;
    private static volatile boolean spyMode;
    private static boolean spySneakForced;
    private static volatile boolean rescueInteractionActive;
    private static volatile Vec3d hostAnchor;
    private static volatile RegistryKey<World> hostAnchorDimension;
    private static RescueNavigation watchdogNavigation;
    private static Vec3d watchdogNavigationTarget;
    private static final Set<BlockPos> watchdogBlockedDoors = new HashSet<>();
    private static int watchdogReplans;
    private static long watchdogNextPlanAt;
    private static Vec3d watchdogWaterLastPosition;
    private static int watchdogWaterStuckTicks;
    private static volatile boolean returningToAnchor;
    private static float returnSavedYaw;
    private static float returnSavedPitch;
    private static volatile DatagramSocket discoverySocket;
    private static volatile boolean autoEnabled;
    private static volatile int autoRescueNoTotemHp = 12;
    private static volatile int autoRescueWithTotemHp = 9;
    private static volatile boolean armorBreakRescueEnabled;
    private static volatile boolean locationWatchdogEnabled = true;
    private static volatile boolean panicDamageAlertsEnabled = true;
    private static volatile boolean panicBlockBreakAlertsEnabled = true;
    private static volatile boolean panicLockdownEnabled = true;
    private static volatile boolean rescueHistoryEnabled = true;
    private static volatile boolean postPullHealingEnabled = true;
    private static volatile boolean postPullCreativeRefillEnabled = true;
    private static volatile int postPullCreativeRefillCount = 8;
    private static volatile long postPullHealingTimeoutMillis = 25_000L;
    private static volatile int postPullHealingMaxThrows = 8;
    private static volatile boolean antiAfkReminderEnabled;
    private static volatile boolean squadTelemetrySharingEnabled = true;
    private static volatile long antiAfkReminderIntervalMillis = 900_000L;
    private static long lastAfkActivityAt, lastAfkReminderAt;
    private static double lastAfkX, lastAfkY, lastAfkZ;
    private static float lastAfkYaw, lastAfkPitch;
    private static boolean afkActivityBaselineReady;
    private static HealingTask healingTask;
    private static DoctorPreparation doctorPreparation;
    private static volatile String lastDoctorResult, doctorLastRescuedOwner;
    private static volatile BlockPos doctorLastRescuedPos;
    private static volatile long doctorDuplicateBlockUntil;
    private static volatile boolean doctorAutoRescueSuppressed, forcedAnchorReturnPending;
    private static String pendingHealingRestoreMode, pendingHealingRestoreCommand, pendingHealingRestoreServer;
    private static String pendingHealingRestoreOwner;
    private static long pendingHealingRestoreNextAt, pendingHealingRestoreStartedAt;
    private static int pendingHealingRestoreAttempts;
    private static int locationWatchdogFailures;
    private static long lastLocationWatchdogFailureAt;
    private static long locationWatchdogNextRecoveryAt;
    private static float lastHostHealth = -1.0f;
    private static long lastPanicAlertAt;
    private static long lastPanicBlockAlertAt;
    private static final Map<BlockPos, PendingBlockBreak> PENDING_PANIC_BLOCK_BREAKS = new HashMap<>();
    private static final Map<String, Long> PANIC_BLOCK_ALERT_HISTORY = new HashMap<>();
    private static long lastTelemetryPublishAt;
    private static long lastTacticalHeartbeatAt;
    private static volatile boolean tacticalHudEnabled = true;
    private static volatile boolean afpSoundsEnabled = true;
    private static volatile boolean soundPullEnabled = true, soundSuccessEnabled = true, soundFailureEnabled = true;
    private static volatile boolean soundConnectionEnabled = true, soundPanicEnabled = true, soundStasisEnabled = true;
    private static volatile boolean soundUiEnabled = true, soundRecoveryEnabled = true;
    private static volatile float afpSoundVolume = 0.65f;
    private static volatile float afpSoundPitchMultiplier = 1.0f;
    private static volatile boolean tacticalHudSoundsEnabled = true;
    private static volatile long tacticalHudRefreshMillis = 2000L;
    private static volatile int tacticalHudPosition = 0;
    private static final String[] TACTICAL_HUD_POSITION_NAMES = {"Справа сверху", "Слева сверху", "Справа снизу", "Слева снизу"};
    private static long tacticalHudLastOfflineCheckAt;
    private static volatile String tacticalHostState = "OFFLINE";
    private static volatile long tacticalHostPing = -1L;
    private static volatile long tacticalHostRefreshMillis = 2000L;
    private static volatile long tacticalLastStatusAt;
    private static volatile String lastTacticalStateSound = "OFFLINE";
    private static long lastPearlPublishAt;
    private static long lastPearlScanAt;
    private static long lastStasisWarningShownAt;
    private static long stasisWarningVisibleUntil;
    private static volatile String localPearlStatus = "UNKNOWN";
    private static UUID localPearlCandidateId;
    private static Vec3d localPearlCandidatePos;
    private static String localPearlCandidateServerHash, localPearlCandidateDimension;
    private static BlockPos localPearlCandidateStasis;
    // Last confirmed stable stasis-pearl location survives entity unloads and game restarts.
    private static Vec3d lastPearlStasisPosition;
    private static String lastPearlStasisDimension;
    private static String lastPearlStasisServerHash;
    private static long lastPearlStasisAt;
    private static boolean pearlAbsenceReminderSent;
    private static long lastPearlReminderAt;
    private static long localPearlStableSince;
    private static boolean localPearlSawDescent;
    private static boolean localPearlSawBubble;
    private static boolean localPearlThrowDirectionValid;
    private static int localPearlBounceCount;
    private static double localPearlPreviousVelocityY;
    private static volatile boolean stasisWarningEnabled = true;
    private static volatile long stasisWarningRepeatMillis = 60_000L;
    private static final boolean[] previousArmorPresent = new boolean[4];
    private static final int[] previousArmorDamage = new int[4];
    private static final int[] previousArmorMaxDamage = new int[4];
    private static final ItemStack[] previousArmorStacks = {ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY, ItemStack.EMPTY};
    private static int brokenArmorMask;
    private static long brokenArmorDetectedAt;
    private static final EquipmentSlot[] ARMOR_SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static long lastAutoPull;
    private static long lastMissingStasisNotice;
    private static KeyBinding pullKey;
    private static RestoreView restoreView;
    private static final String DEFAULT_RELAY = "https://autofarexpull.onrender.com";
    private static volatile boolean autoHostEnabled = true;
    private static volatile boolean autoResumeClient = true;
    private static volatile boolean autoReconnectMinecraftEnabled = true;
    private static volatile boolean reconnectStateDetectionEnabled = true;
    private static volatile String minecraftReconnectState = "CONNECTED";
    private static long lastReconnectStateNoticeAt;
    private static volatile String lastMinecraftServerAddress, lastMinecraftServerName;
    private static volatile String lastTrustedServerAddress, lastTrustedDimension;
    private static volatile int lastTrustedX, lastTrustedY, lastTrustedZ;
    private static long lastTrustedSaveAt, lastMinecraftReconnectAttemptAt;
    private static boolean trustedRejoinCheckPending;
    private static volatile boolean sessionRestoreChecked;
    private static volatile String savedRole = "";
    private static volatile String savedHostLogin, savedHostPassword;
    private static volatile String savedHostServer, savedHostDimension;
    private static volatile double savedHostX, savedHostY, savedHostZ;
    private static volatile String savedClientRoom, savedClientLogin, savedClientPassword, savedClientRelay;
    private static volatile String savedClientMode = "RELAY", savedClientAddress;
    private static volatile long reconnectGeneration;
    private static final List<HubAction> hubRoute = new ArrayList<>();
    private static volatile String hubRouteServerAddress, hubSpawnDimension, hubTargetDimension;
    private static volatile double hubSpawnX, hubSpawnY, hubSpawnZ, hubTargetX, hubTargetY, hubTargetZ;
    private static volatile boolean hubRecording, hubRouteFinalized, hubReplayActive, hubRecoveryTriggered;
    private static volatile boolean hubReplayFailed;
    private static final Map<String, AutoBotSkill> AUTOBOT_SKILLS = new LinkedHashMap<>();
    private static final Map<String, AutoBotCatalogEntry> AUTOBOT_REMOTE_CATALOG = new ConcurrentHashMap<>();
    private static final Set<String> AUTOBOT_SUBSCRIPTIONS = ConcurrentHashMap.newKeySet();
    private static final List<HubAction> autobotRecordingActions = new ArrayList<>();
    private static volatile boolean autobotRecording;
    private static volatile String autobotRecordingServer;
    private static String autobotLastScreenTitle;
    private static volatile boolean autobotCatalogReceiving;
    private static final Map<String, Boolean> AUTOBOT_BIND_PREVIOUS = new ConcurrentHashMap<>();
    private static final Map<String, Integer> AUTOBOT_BIND_CODES = new ConcurrentHashMap<>();
    private static final Map<String, Integer> AUTOBOT_BIND_MODIFIERS = new ConcurrentHashMap<>();
    private static final Map<String, Set<Integer>> AUTOBOT_BIND_KEY_SEQUENCES = new ConcurrentHashMap<>();
    private static final Set<Integer> autobotChordCaptured = new HashSet<>();
    private static final List<AutoBotItemTrigger> AUTOBOT_ITEM_TRIGGERS = new ArrayList<>();
    private static volatile boolean autobotItemActivationEnabled;
    private static volatile long lastAutoBotItemTriggerAt;
    private static volatile boolean autobotPlaybackActive, autobotReturning;
    private static volatile String autobotActiveSkillId;
    private static long autobotReturnStartedAt;
    private static List<HubAction> autobotPlaybackActions = List.of();
    private static int autobotPlaybackIndex, autobotPlaybackTicksLeft, autobotPlaybackPauseTicks;
    private static long autobotPlaybackWaitStartedAt;
    private static long autobotNavigationWaitStartedAt;
    private static Vec3d autobotNavigationStartPos, autobotNavigationLastPos;
    private static RegistryKey<World> autobotNavigationStartDimension;
    private static int autobotNavigationStableTicks;
    private static boolean autobotNavigationObservedMove;
    private static long autobotLastBlockInteractionTick = Long.MIN_VALUE;
    private static int autobotBlockInteractionRetries;
    private static BlockPos autobotChatBreakingBlock;
    private static boolean autobotChatUseTriggered;
    private static int hubReplayIndex, hubReplayTicksLeft;
    private static String hubLastScreenTitle;
    private static long hubReplayWaitStartedAt;
    private static long sessionRestoreStartedAt;
    private static long hostWorldMissingSince;
    private static boolean hostWorldMissingNoticeSent;
    private static final String EOF = "\u0000AFP_EOF";
    private static final Map<String, String> relayProximity = new ConcurrentHashMap<>();
    private static long lastRelayPositionPublish;
    private static long lastSmartInventoryAction;
    private static long lastFoodAction;
    private static int autoFoodReturnSlot = -1;
    private static boolean autoFoodActive;
    private static int discardRetreatTicks;
    private static float discardRetreatYaw;
    private static float discardOriginalYaw;
    private static Vec3d lastObservedPosition;
    private static RegistryKey<World> lastObservedDimension;
    private static boolean lastObservedAlive;
    private static volatile boolean homeRecoveryActive;
    private static volatile boolean homeCooldownSharingEnabled = true;
    private static boolean homeRecoveryCooldownPending;
    private static boolean homeRecoveryWalkPending;
    private static long homeRecoveryCommandStartedAt;
    private static final Map<String, Long> HOME_COOLDOWN_UNTIL = new ConcurrentHashMap<>();
    private static volatile CooldownQuorum activeCooldownQuorum;
    private static long lastCooldownQuorumQueryAt;
    private static String lastCooldownQuorumServerHash;
    private static volatile String creativeCommandHint, creativeCommandHintServerHash;
    private static volatile String creativeModeCommandHint, creativeModeCommandHintServerHash;
    private static volatile String survivalCommandHint, survivalCommandHintServerHash;
    private static volatile boolean creativeModePreviouslyObserved;
    private static volatile String creativeModeKnownServerHash;
    private static final Pattern HOME_COOLDOWN_DURATION = Pattern.compile("(?i)(\\d{1,4})\\s*(seconds?|secs?|s|minutes?|mins?|m|секунд\\w*|сек\\.?|минут\\w*|мин\\.?)");
    private static volatile boolean homeRecoveryDeathPending;
    private static volatile boolean homeRecoverySuggestionsPending;
    private static volatile List<String> homeRecoveryNames = List.of();
    private static long lastHomeSuggestionsRequestAt;
    private static String lastHomeSuggestionsRequestServerHash;
    private static int homeRecoveryIndex;
    private static long homeRecoveryNextActionAt;
    private static long homeRecoverySuggestionsStartedAt;
    private static long homeRecoveryGeneration;
    private static int commandCompletionSequence;
    private static int homeRecoveryCompletionId = -1;
    private static boolean homeRecoveryCommandIssued;
    private static boolean homeRecoveryTabFallbackRequested;
    private static Vec3d homeRecoveryTarget;
    private static RegistryKey<World> homeRecoveryDimension;
    private static Vec3d homeRecoveryCommandStartPosition;
    private static RegistryKey<World> homeRecoveryCommandStartDimension;
    private static volatile String preferredRecoveryHome;
    private static volatile String lastConnectedHostName, lastConnectedRoom, lastConnectedAddress, lastConnectedRelayUrl;
    private static RescueNavigation rescueNavigation;
    private static BlockPos rescueBreakingBlock;
    private static volatile Vec3d discoveryPosition;
    private static volatile String discoveryWorldFingerprint;
    private static volatile String discoveryFingerprintSource;
    private static final List<DiscoverEntry> DISCOVER_ENTRIES = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static volatile DiscoverScreen activeDiscoverScreen;
    private static volatile int reconnectAttempts = 3;
    private static volatile long reconnectIntervalMillis = 3_600_000L;
    private static volatile String advertisementMessage = "";
    private static volatile boolean advertisementEnabled;
    private static volatile int advertisementIntervalValue = 1;
    private static volatile String advertisementIntervalUnit = "минуты";
    private static volatile long advertisementNextSendAt;

    @Override public void onInitializeClient() {
        loadRelayConfig();
        loadPersistentSettings();
        loadHubRoute();
        loadAutoBotData();
        loadSquadCache();
        loadHomeCooldownCache();
        loadRelaySession();
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            ScreenMouseEvents.beforeMouseClick(screen).register((clickedScreen, context) -> {
                recordHubMenuClick(clickedScreen, context.x(), context.y(), context.button());
                recordAutoBotMenuClick(clickedScreen, context.x(), context.y(), context.button());
            });
            if (screen instanceof AccessibilityOptionsScreen) {
                Screens.getButtons(screen).add(ButtonWidget.builder(Text.literal("AutoFarexPull — Настройки"),
                        button -> client.setScreen(new RelaySettingsScreen(screen)))
                        .dimensions(width / 2 - 100, height - 60, 200, 20).build());
            }
        });
        KeyBinding.Category category = KeyBinding.Category.create(net.minecraft.util.Identifier.of("autofarexpull", "controls"));
        pullKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.autofarexpull.pull", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_PAGE_UP, category));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommandManager.literal("afp")
                        .then(ClientCommandManager.literal("host")
                                .then(ClientCommandManager.argument("password", StringArgumentType.word())
                                        .executes(ctx -> {
                                            String password = StringArgumentType.getString(ctx, "password");
                                            startHost(password);
                                            feedback("Host запускается на порту " + PORT + ". Пароль комнаты установлен.", "gold");
                                            return 1;
                                        })))
                        .then(ClientCommandManager.literal("record")
                                .then(ClientCommandManager.literal("hub")
                                        .executes(ctx -> {
                                            MinecraftClient mc = MinecraftClient.getInstance();
                                            ServerInfo server = mc.getCurrentServerEntry();
                                            if (mc.player == null || mc.world == null || server == null || server.address == null) {
                                                feedback("Для записи HUB нужно находиться на сервере.", "red"); return 0;
                                            }
                                            beginHubRecording(mc, server);
                                            feedback("Запись HUB начата. Пройди маршрут до точки Host и выполни /afp record hub stop.", "aqua");
                                            return 1;
                                        })
                                        .then(ClientCommandManager.literal("stop").executes(ctx -> {
                                            MinecraftClient mc = MinecraftClient.getInstance();
                                            if (!hubRecording || hubRoute.isEmpty()) {
                                                feedback("Активная запись HUB отсутствует.", "yellow"); return 0;
                                            }
                                            finalizeHubRoute(mc);
                                            return hubRouteFinalized ? 1 : 0;
                                        })))
                        )
                        .then(ClientCommandManager.literal("autobot")
                                .executes(ctx -> { MinecraftClient mc = MinecraftClient.getInstance(); mc.execute(() -> mc.setScreen(new AutoBotScreen(mc.currentScreen))); return 1; })
                                .then(ClientCommandManager.literal("record").executes(ctx -> beginAutoBotRecording(MinecraftClient.getInstance(), MinecraftClient.getInstance().getCurrentServerEntry()) ? 1 : 0))
                                .then(ClientCommandManager.literal("stop").then(ClientCommandManager.argument("name", StringArgumentType.greedyString()).executes(ctx -> finishAutoBotRecording(StringArgumentType.getString(ctx, "name")) ? 1 : 0)))
                                .then(ClientCommandManager.literal("cancel").executes(ctx -> { if (!autobotRecording) { feedback("Активной записи AutoBot нет.", "yellow"); return 0; } cancelAutoBotRecording("отменено пользователем"); return 1; }))
                                .then(ClientCommandManager.literal("list").executes(ctx -> { listAutoBotSkills(); return 1; }))
                                .then(ClientCommandManager.literal("delete").then(ClientCommandManager.argument("id", StringArgumentType.word()).executes(ctx -> deleteAutoBotSkill(StringArgumentType.getString(ctx, "id")) ? 1 : 0)))
                                .then(ClientCommandManager.literal("catalog").executes(ctx -> {
                                    if (!clientSessionAuthenticated || clientConnection == null) { feedback("Сначала подключись к Host.", "red"); return 0; }
                                    AUTOBOT_REMOTE_CATALOG.clear(); sendClient("AUTOBOT_CATALOG_GET"); feedback("Запрашиваю каталог навыков Host...", "aqua"); return 1;
                                }))
                                .then(ClientCommandManager.literal("subscribe").then(ClientCommandManager.argument("id", StringArgumentType.word()).executes(ctx -> setAutoBotSubscription(StringArgumentType.getString(ctx, "id"), true))))
                                .then(ClientCommandManager.literal("unsubscribe").then(ClientCommandManager.argument("id", StringArgumentType.word()).executes(ctx -> setAutoBotSubscription(StringArgumentType.getString(ctx, "id"), false)))))
                        .then(ClientCommandManager.literal("advertisement").executes(ctx -> {
                            MinecraftClient mc = MinecraftClient.getInstance();
                            mc.execute(() -> mc.setScreen(new AdvertisementScreen(mc.currentScreen)));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("settings").executes(ctx -> {
                            MinecraftClient mc = MinecraftClient.getInstance();
                            mc.execute(() -> mc.setScreen(new RelaySettingsScreen(mc.currentScreen)));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("reconnect").executes(ctx -> {
                            if ("LAN_CLIENT".equals(savedRole) && savedClientAddress != null && savedClientPassword != null) {
                                connect(savedClientAddress, PORT, savedClientPassword, false, true);
                                feedback("[AFP] Ручной цикл переподключения LAN запущен.", "aqua");
                            } else if ("CLIENT".equals(savedRole) && savedClientRoom != null && savedClientPassword != null) {
                                relayBaseUrl = savedClientRelay == null ? relayBaseUrl : savedClientRelay;
                                connectRelay(savedClientRoom, savedClientPassword, false, true);
                                feedback("[AFP] Ручной цикл переподключения Relay запущен.", "aqua");
                            } else {
                                feedback("Нет сохранённой клиентской сессии для переподключения.", "red");
                                return 0;
                            }
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("help").executes(ctx -> {
                            MinecraftClient mc = MinecraftClient.getInstance();
                            mc.execute(() -> mc.setScreen(new HelpInfoScreen(mc.currentScreen, false)));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("info").executes(ctx -> {
                            MinecraftClient mc = MinecraftClient.getInstance();
                            mc.execute(() -> mc.setScreen(new HelpInfoScreen(mc.currentScreen, true)));
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("spymode").executes(ctx -> {
                            spyMode = !spyMode;
                            savePersistentSettings();
                            feedback("SpyMode " + (spyMode ? "ВКЛЮЧЁН — Farex удерживает Shift." : "ВЫКЛЮЧЕН — Shift отпущен."), spyMode ? "light_purple" : "yellow");
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("connect")
                                .then(ClientCommandManager.argument("address", StringArgumentType.word())
                                        .then(ClientCommandManager.argument("password", StringArgumentType.word())
                                                .executes(ctx -> {
                                                    connect(StringArgumentType.getString(ctx, "address"), PORT,
                                                            StringArgumentType.getString(ctx, "password"));
                                                    feedback("Подключение к " + StringArgumentType.getString(ctx, "address") + ":" + PORT + "...", "aqua");
                                                    return 1;
                                                }))))
                        .then(ClientCommandManager.literal("joinrelay")
                                .then(ClientCommandManager.argument("room", StringArgumentType.word())
                                        .then(ClientCommandManager.argument("host", StringArgumentType.word()).executes(ctx -> {
                                            String room = StringArgumentType.getString(ctx, "room");
                                            MinecraftClient mc = MinecraftClient.getInstance();
                                            mc.execute(() -> mc.setScreen(new ConnectPromptScreen(mc.currentScreen, true, room, null)));
                                            return 1;
                                        }))))
                        .then(ClientCommandManager.literal("joinlan")
                                .then(ClientCommandManager.argument("address", StringArgumentType.word())
                                        .then(ClientCommandManager.argument("host", StringArgumentType.word()).executes(ctx -> {
                                            String address = StringArgumentType.getString(ctx, "address");
                                            MinecraftClient mc = MinecraftClient.getInstance();
                                            mc.execute(() -> mc.setScreen(new ConnectPromptScreen(mc.currentScreen, false, null, address)));
                                            return 1;
                                        }))))
                        .then(ClientCommandManager.literal("stasisat").executes(ctx -> {
                            MinecraftClient mc = MinecraftClient.getInstance();
                            if (!(mc.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
                                feedback("Сначала наведи прицел на блок.", "red"); return 0;
                            }
                            BlockPos pos = hit.getBlockPos().toImmutable();
                            if (mc.world == null || !isValidStasisBlock(mc.world.getBlockState(pos))) {
                                feedback("Это не точка спасения. Подойдут люки, кнопки и рычаги.", "red"); return 0;
                            }
                            localStasis = pos;
                            // A new mechanism invalidates all evidence gathered around the old chamber.
                            localPearlCandidateId = null;
                            localPearlCandidatePos = null;
                            localPearlStableSince = 0L;
                            localPearlSawDescent = false;
                            localPearlSawBubble = false;
                            localPearlBounceCount = 0;
                            localPearlPreviousVelocityY = 0.0;
                            localPearlStatus = "UNKNOWN";
                            // A newly selected chamber must receive its own immediate
                            // absence reminder; do not inherit the previous chamber's
                            // repeat-delay window.
                            pearlAbsenceReminderSent = false;
                            lastPearlReminderAt = 0L;
                            lastStasisWarningShownAt = 0L;
                            stasisWarningVisibleUntil = 0L;
                            savePersistentSettings();
                            if (clientConnection != null) sendClient("SET|" + pos.getX() + "|" + pos.getY() + "|" + pos.getZ());
                            feedback("Точка спасения сохранена (" + stasisType(mc.world.getBlockState(pos)) + "): " + pos.toShortString(), "green");
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("pull").executes(ctx -> {
                            if (localStasis == null) {
                                feedback("У вас не задана точка спасения! Наведитесь на люк, кнопку или рычаг и выполните /afp stasisat.", "red");
                                return 0;
                            }
                            if (HOST_RUNNING.get()) RESCUE_QUEUE.add(new RescueRequest("HOST", localStasis, "Ручной запрос"));
                            else sendEscapeRequest("Ручной запрос");
                            feedback("Запрос спасения отправлен.", "gold"); return 1;
                        }))
                        .then(ClientCommandManager.literal("discover").executes(ctx -> {
                            discoverHosts();
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("relay")
                                .then(ClientCommandManager.literal("set")
                                        .then(ClientCommandManager.argument("url", StringArgumentType.greedyString()).executes(ctx -> {
                                            String url = StringArgumentType.getString(ctx, "url");
                                            try {
                                                relayBaseUrl = normalizeRelayBase(url);
                                                loadRelaySession();
                                                saveRelayConfig();
                                                savePersistentSettings();
                                                RelayHostTransport active = relayHostTransport;
                                                if (HOST_RUNNING.get() && active != null) active.close();
                                                feedback("[Relay] Сервер сохранён: " + relayBaseUrl, "green");
                                            } catch (Exception e) { feedback("[Relay] Неверный адрес. Используй https://адрес-сервера", "red"); }
                                            return 1;
                                        })))
                                .then(ClientCommandManager.literal("connect")
                                        .then(ClientCommandManager.argument("room", StringArgumentType.word())
                                                .then(ClientCommandManager.argument("password", StringArgumentType.word()).executes(ctx -> {
                                                    connectRelay(StringArgumentType.getString(ctx, "room"), StringArgumentType.getString(ctx, "password"));
                                                    feedback("[Relay] Подключаемся к комнате " + StringArgumentType.getString(ctx, "room") + " на " + relayBaseUrl, "aqua");
                                                    return 1;
                                                }))))
                                .then(ClientCommandManager.literal("status").executes(ctx -> {
                                    feedback("[Relay] Сервер: " + (relayBaseUrl.isBlank() ? "не настроен" : relayBaseUrl), "aqua");
                                    feedback("[Relay] Комната Host: " + (hostRelayRoom == null ? (relayRoomCode == null ? "ещё не создана" : relayRoomCode + " (сохранена)") : hostRelayRoom), "gray"); return 1;
                                })))
                        .then(ClientCommandManager.literal("clients").executes(ctx -> {
                            feedback("Подключено клиентов: " + PEERS.size(), "aqua");
                            PEERS.values().forEach(peer -> feedback(" • " + peer.name, "gray")); return 1;
                        }))
                        .then(ClientCommandManager.literal("history")
                                .executes(ctx -> { showRescueHistory(); return 1; })
                                .then(ClientCommandManager.literal("clear").executes(ctx -> { clearRescueHistory(); return 1; }))
                                .then(ClientCommandManager.literal("export").executes(ctx -> { exportRescueHistory(); return 1; })))
                        .then(ClientCommandManager.literal("panic").executes(ctx -> {
                            if (!HOST_RUNNING.get()) { feedback("Panic Lockdown доступен только на Host.", "red"); return 0; }
                            broadcastHostAlert("РУЧНАЯ ТАКТИЧЕСКАЯ ТРЕВОГА — Host запросил немедленное внимание команды.");
                            feedback("Panic Lockdown отправлен всем подключённым клиентам этой комнаты.", "red");
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("playersinfo").executes(ctx -> {
                            MinecraftClient mc = MinecraftClient.getInstance();
                            if (HOST_RUNNING.get()) {
                                SQUAD_VIEW.clear();
                                if (mc.player != null) {
                                    int totems = 0;
                                    for (int i = 0; i < mc.player.getInventory().size(); i++) {
                                        ItemStack stack = mc.player.getInventory().getStack(i);
                                        if (stack.isOf(Items.TOTEM_OF_UNDYING)) totems += stack.getCount();
                                    }
                                    SQUAD_VIEW.put(currentPlayerName(), new SquadStatusEntry(currentPlayerName(), mc.player.getHealth(), mc.player.getMaxHealth(),
                                            totems, localArmorStatus(mc.player), localPearlStatus, true, System.currentTimeMillis()));
                                }
                                for (ClientPeer peer : PEERS.values()) {
                                    boolean fresh = peer.lastTelemetryAt > 0L && System.currentTimeMillis() - peer.lastTelemetryAt <= 10000L;
                                    SQUAD_VIEW.put(peer.name, new SquadStatusEntry(peer.name, fresh ? peer.health : -1.0f, fresh ? peer.maxHealth : -1.0f,
                                            fresh ? peer.totems : 0, fresh ? peer.armorStatus : "UNKNOWN", verifyPeerPearl(mc, peer), true, peer.lastTelemetryAt));
                                }
                                for (SquadStatusEntry entry : SQUAD_LAST_KNOWN.values()) if (!entry.online()) SQUAD_VIEW.put(entry.name(), entry);
                                mc.execute(() -> mc.setScreen(new SquadStatusScreen(mc.currentScreen)));
                            } else if (clientSessionAuthenticated && clientConnection != null) {
                                SQUAD_VIEW.clear();
                                mc.execute(() -> mc.setScreen(new SquadStatusScreen(mc.currentScreen)));
                                sendClient("PLAYERSINFO");
                            } else {
                                feedback("Нет активной AFP-сессии.", "yellow");
                                return 0;
                            }
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("disconnect").executes(ctx -> {
                            savedRole = ""; savePersistentSettings(); disconnect();
                            feedback("Соединение закрыто. Автовосстановление Client отключено.", "yellow"); return 1;
                        }))
                        .then(ClientCommandManager.literal("stop").executes(ctx -> {
                            savedRole = ""; spyMode = false; stopHost(); savePersistentSettings();
                            feedback("Host остановлен. Автозапуск Host отключён.", "yellow"); return 1;
                        }))
                        .then(ClientCommandManager.literal("status").executes(ctx -> {
                            feedback("Режим: " + (HOST_RUNNING.get() ? "HOST" : clientConnection != null ? "CLIENT" : "OFFLINE"), "gold");
                            feedback("Точка спасения: " + (localStasis == null ? "не задана" : localStasis.toShortString()), "aqua");
                            feedback("Клиентов: " + PEERS.size(), "gray");
                            feedback("Relay: " + (relayBaseUrl.isBlank() ? "не настроен" : relayBaseUrl) + (hostRelayRoom == null ? "" : " | комната " + hostRelayRoom), "aqua"); return 1;
                        }))
                        .then(ClientCommandManager.literal("enable").executes(ctx -> { autoEnabled = true; savePersistentSettings(); feedback("Автоспасение включено.", "green"); return 1; }))
                        .then(ClientCommandManager.literal("disable").executes(ctx -> { autoEnabled = false; savePersistentSettings(); feedback("Автоспасение выключено.", "yellow"); return 1; }))
                        .then(ClientCommandManager.literal("info").executes(ctx -> {
                            feedback("/afp host <пароль> — запустить Host (порт 25586)", "gold");
                            feedback("/afp connect <ip> <пароль> — прямое LAN TCP подключение", "aqua");
                            feedback("Relay по умолчанию: https://autofarexpull.onrender.com; смена: /afp relay set <https://server>", "aqua");
                            feedback("/afp relay connect <room> <пароль> — подключиться через Relay", "aqua");
                            feedback("/afp relay status — адрес сервера и текущая комната", "aqua");
                            feedback("/afp settings — открыть настройки AutoFarexPull", "aqua");
                            feedback("/afp spymode — включить/выключить SpyMode (Shift)", "light_purple");
                            feedback("/afp stasisat — сохранить люк, кнопку или рычаг; /afp discover — поиск в LAN и Relay", "green");
                            feedback("/afp pull — тест спасения; /afp clients; /afp disconnect", "light_purple");
                            feedback("Точка спасения: " + (localStasis == null ? "не задана" : localStasis.toShortString()) + ". Поддерживаются люки, кнопки и рычаги.", "gray"); return 1;
                        }))
        ));
        ClientSendMessageEvents.COMMAND.register(AutoFarexPull::recordAutoBotCommand);
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            recordHomeCooldownMessage(message.getString());
            recordReconnectStateMessage(message.getString());
        });
        ClientReceiveMessageEvents.CHAT.register((message, signedMessage, sender, params, timestamp) -> {
            recordHomeCooldownMessage(message.getString());
            recordReconnectStateMessage(message.getString());
        });
        ClientTickEvents.END_CLIENT_TICK.register(AutoFarexPull::tick);
        HudElementRegistry.addLast(net.minecraft.util.Identifier.of("autofarexpull", "tactical_status"), (drawContext, deltaTracker) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc == null || mc.player == null || !tacticalHudEnabled || !clientSessionAuthenticated) return;
            long age = System.currentTimeMillis() - tacticalLastStatusAt;
            String state = age > tacticalHudOfflineTimeoutMillis() ? "OFFLINE" : tacticalHostState;
            int color = "READY".equals(state) ? 0xFF55FF55 : "BUSY".equals(state) ? 0xFFFFAA00 : 0xFFFF5555;
            int screenW = mc.getWindow().getScaledWidth(), screenH = mc.getWindow().getScaledHeight();
            int x = (tacticalHudPosition == 1 || tacticalHudPosition == 3) ? 8 : screenW - 112;
            int y = (tacticalHudPosition >= 2) ? screenH - 46 : 8;
            drawContext.fill(x - 7, y - 4, x + 104, y + 34, 0x88000000);
            int bars = state.equals("OFFLINE") ? 0 : tacticalHostPing < 0 ? 1 : tacticalHostPing < 80 ? 5 : tacticalHostPing < 150 ? 4 : tacticalHostPing < 250 ? 3 : tacticalHostPing < 400 ? 2 : 1;
            String pingSprite = bars == 0 ? "server_list/unreachable" : "server_list/ping_" + bars;
            drawContext.drawGuiTexture(RenderPipelines.GUI_TEXTURED,
                    net.minecraft.util.Identifier.of("minecraft", pingSprite), x, y + 3, 10, 8);
            drawContext.drawTextWithShadow(mc.textRenderer, Text.literal(state), x + 31, y + 1, color);
            String ping = state.equals("OFFLINE") ? "-- ms" : tacticalHostPing < 0 ? "... ms" : tacticalHostPing + " ms";
            drawContext.drawTextWithShadow(mc.textRenderer, Text.literal(ping), x + 31, y + 14, 0xFFFFFFFF);
        });
        HudElementRegistry.addLast(net.minecraft.util.Identifier.of("autofarexpull", "stasis_warning"), (drawContext, deltaTracker) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            long now = System.currentTimeMillis();
            if (mc == null || mc.player == null || mc.world == null || !stasisWarningEnabled || now > stasisWarningVisibleUntil) return;
            Text warning = Text.literal("Ваш эндер жемчуг не находится в стазис камере!")
                    .styled(style -> style.withBold(true).withColor(0xFFAA0000));
            drawContext.drawCenteredTextWithShadow(mc.textRenderer, warning,
                    mc.getWindow().getScaledWidth() / 2, 18, 0xFFAA0000);
        });
        System.out.println(TAG + "All-In-One initialized");
    }

    private static String currentPlayerName() {
        MinecraftClient mc = MinecraftClient.getInstance();
        String name = mc == null || mc.getSession() == null ? "Player" : mc.getSession().getUsername();
        return name == null || name.isBlank() ? "Player" : name.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    private static void startHost(String password) {
        startHost(password, true);
    }

    private static void startHost(String password, boolean captureProfile) {
        if (password.length() < 4 || password.length() > 128) { feedback("Пароль должен содержать 4–128 символов.", "red"); return; }
        if (!HOST_RUNNING.compareAndSet(false, true)) { feedback("Host уже запускается или работает.", "yellow"); return; }
        disconnect();
        localLogin = currentPlayerName(); localPassword = password;
        savedRole = "HOST"; savedHostLogin = localLogin; savedHostPassword = password;
        MinecraftClient startClient = MinecraftClient.getInstance();
        // An explicit/manual Host start captures the player's current location.
        // Automatic session restoration calls startHost(..., false) and keeps the saved anchor.
        final boolean captureCurrentProfile = captureProfile;
        if (captureCurrentProfile) saveHostWorldProfile(startClient);
        savePersistentSettings();
        if (!captureCurrentProfile && savedHostDimension != null) {
            Identifier savedDimension = Identifier.tryParse(savedHostDimension);
            if (savedDimension != null) {
                hostAnchor = new Vec3d(savedHostX, savedHostY, savedHostZ);
                hostAnchorDimension = RegistryKey.of(RegistryKeys.WORLD, savedDimension);
            }
        }
        Thread t = new Thread(() -> {
            ServerSocket server = null;
            try {
                try {
                    server = new ServerSocket();
                    server.setReuseAddress(true);
                    server.bind(new InetSocketAddress(PORT));
                    hostServer = server;
                } catch (IOException bindError) {
                    if (server != null) try { server.close(); } catch (IOException ignored) { }
                    server = null;
                    feedback("LAN Host не смог занять порт " + PORT + ": " + bindError.getMessage()
                            + ". Relay продолжит работу; прямое LAN-подключение недоступно.", "yellow");
                }

                MinecraftClient mc = MinecraftClient.getInstance();
                mc.execute(() -> {
                    if (mc.player != null && mc.world != null) {
                        if (captureCurrentProfile || hostAnchor == null || hostAnchorDimension == null) {
                            hostAnchor = mc.player.getEntityPos();
                            hostAnchorDimension = mc.world.getRegistryKey();
                            lastObservedPosition = hostAnchor;
                            lastObservedDimension = hostAnchorDimension;
                            lastObservedAlive = mc.player.isAlive();
                            returningToAnchor = false;
                            forcedAnchorReturnPending = false;
                            watchdogNavigation = null;
                            watchdogNavigationTarget = null;
                            watchdogBlockedDoors.clear();
                            watchdogReplans = 0;
                            watchdogNextPlanAt = 0L;
                            watchdogWaterLastPosition = null;
                            watchdogWaterStuckTicks = 0;
                            locationWatchdogFailures = 0;
                            locationWatchdogNextRecoveryAt = 0L;
                            lastLocationWatchdogFailureAt = 0L;
                        }
                        feedback("Точка возврата Farex сохранена: " + hostAnchor.toString(), "light_purple");
                        startDoctorPreparation(mc);
                    }
                });

                if (server != null) startDiscoveryResponder();
                startRelayHost();
                feedback(server != null
                        ? "Host готов. LAN порт " + PORT + ". Relay запускается параллельно."
                        : "Host работает через Relay. LAN-порт занят другим процессом.", server != null ? "green" : "yellow");
                playAfpSound("CONNECTION");

                if (server != null) {
                    while (HOST_RUNNING.get()) {
                        Socket socket = server.accept();
                        Thread peerThread = new Thread(() -> {
                            try { handlePeer(new EncryptedLineConnection(new TcpLineConnection(socket), localPassword)); }
                            catch (Exception e) { try { socket.close(); } catch (IOException ignored) { } }
                        }, "AFP-peer-" + socket.getRemoteSocketAddress());
                        peerThread.setDaemon(true); peerThread.start();
                    }
                } else {
                    while (HOST_RUNNING.get()) Thread.sleep(250L);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                if (HOST_RUNNING.get()) feedback("Ошибка Host: " + e.getMessage(), "red");
            } finally {
                HOST_RUNNING.set(false); doctorPreparation = null; hostServer = null;
                if (server != null) try { server.close(); } catch (IOException ignored) { }
                for (ClientPeer peer : PEERS.values()) peer.connection.close();
                PEERS.clear();
                RelayHostTransport relay = relayHostTransport; relayHostTransport = null; hostRelayRoom = null;
                if (relay != null) relay.close();
                DatagramSocket ds = discoverySocket; discoverySocket = null;
                if (ds != null) ds.close();
            }
        }, "AFP-host"); t.setDaemon(true); t.start();
    }

    private static void handlePeer(LineConnection connection) {
        String name = "unknown";
        try (connection) {
            String hello = connection.readLine();
            if (hello == null || !hello.startsWith("HELLO|")) return;
            name = hello.substring(6).replaceAll("[^A-Za-z0-9_.-]", "_");
            if (name.isBlank()) { connection.writeLine("DENIED"); return; }
            byte[] salt = new byte[16], nonce = new byte[32]; RANDOM.nextBytes(salt); RANDOM.nextBytes(nonce);
            connection.writeLine("CHALLENGE|" + Base64.getEncoder().encodeToString(salt) + "|" + Base64.getEncoder().encodeToString(nonce));
            String proof = connection.readLine();
            byte[] expected = hmac(derive(localPassword.toCharArray(), salt), nonce);
            if (proof == null || !MessageDigest.isEqual(expected, Base64.getDecoder().decode(proof))) { connection.writeLine("DENIED"); return; }
            connection.writeLine("WELCOME");
            if (connection instanceof EncryptedLineConnection encrypted && encrypted.delegate instanceof RelayVirtualConnection relayPeer) relayPeer.authorize();
            connection.setReadTimeout(0);
            String displayName = name;
            String peerId = displayName + "-" + Long.toUnsignedString(RANDOM.nextLong(), 36);
            ClientPeer peer = new ClientPeer(peerId, displayName, connection); PEERS.put(peerId, peer);
            SquadStatusEntry previous = SQUAD_LAST_KNOWN.get(displayName);
            SQUAD_LAST_KNOWN.put(displayName, previous == null
                    ? new SquadStatusEntry(displayName, -1.0f, -1.0f, 0, "UNKNOWN", "UNKNOWN", true, System.currentTimeMillis())
                    : previous.withOnline(true));
            feedback("Подключился клиент: " + displayName, "aqua");
            sendAutoBotCatalog(connection);
            String line;
            while ((line = connection.readLine()) != null && !EOF.equals(line)) {
                if (line.startsWith("SET|")) {
                    String[] parts = line.split("\\|");
                    if (parts.length == 4) {
                        BlockPos pos = new BlockPos(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
                        peer.stasis = pos;
                        peer.remotePearlStatus = "UNKNOWN"; peer.lastRemotePearlAt = 0L;
                        feedback(name + " назначил точку спасения " + pos.toShortString(), "light_purple");
                    }
                } else if (line.startsWith("PONG|")) {
                    String[] pong = line.split("\\|", 3);
                    if (pong.length == 3) try {
                        long sentAt = Long.parseLong(pong[1]);
                        long refresh = Math.max(1000L, Math.min(10000L, Long.parseLong(pong[2])));
                        long measured = Math.max(0L, Math.min(60000L, System.currentTimeMillis() - sentAt));
                        peer.pingMillis = measured;
                        peer.lastPingAt = System.currentTimeMillis();
                        connection.writeLine("HUD|" + (autobotRecording || autobotPlaybackActive || autobotReturning || rescueNavigation != null || !RESCUE_QUEUE.isEmpty() || homeRecoveryActive || returningToAnchor ? "BUSY" : "READY") + "|" + measured + "|" + refresh);
                    } catch (NumberFormatException ignored) { }
                } else if (line.startsWith("SHARE|")) {
                    peer.shareTelemetry = line.equals("SHARE|1");
                    if (!peer.shareTelemetry) {
                        peer.health = -1.0f; peer.maxHealth = -1.0f; peer.totems = 0; peer.armorStatus = "UNKNOWN"; peer.lastTelemetryAt = 0L;
                        peer.pearlStatus = "UNKNOWN"; peer.pearlPos = null; peer.lastPearlAt = 0L;
                        peer.remotePearlStatus = "UNKNOWN"; peer.lastRemotePearlAt = 0L;
                        peer.pearlTrajectoryExpected = false; peer.pearlTrajectoryStatus = "UNKNOWN";
                        peer.pearlTrajectoryPos = null; peer.lastPearlTrajectoryAt = 0L;
                        SQUAD_LAST_KNOWN.put(peer.name, new SquadStatusEntry(peer.name, -1.0f, -1.0f, 0, "UNKNOWN", "UNKNOWN", true, System.currentTimeMillis()));
                        saveSquadCache();
                    }
                } else if (line.startsWith("DOCTOR_HEALTH|")) {
                    String[] health = line.split("\\|", 3);
                    if (health.length == 3) try {
                        peer.doctorHealth = Math.max(0.0f, Math.min(2048.0f, Float.parseFloat(health[1])));
                        peer.doctorMaxHealth = Math.max(1.0f, Math.min(2048.0f, Float.parseFloat(health[2])));
                        peer.lastDoctorHealthAt = System.currentTimeMillis();
                    } catch (NumberFormatException ignored) { }
                } else if (line.startsWith("TELEMETRY|") && peer.shareTelemetry) {
                    String[] telemetry = line.split("\\|", 5);
                    if (telemetry.length == 5) {
                        try {
                            peer.health = Math.max(0.0f, Math.min(2048.0f, Float.parseFloat(telemetry[1])));
                            peer.maxHealth = Math.max(1.0f, Math.min(2048.0f, Float.parseFloat(telemetry[2])));
                            peer.totems = Math.max(0, Math.min(999, Integer.parseInt(telemetry[3])));
                            peer.armorStatus = switch (telemetry[4]) {
                                case "Отлично", "В норме", "С повреждениями", "Плохо", "Сломана", "Нету" -> telemetry[4];
                                default -> "UNKNOWN";
                            };
                            peer.lastTelemetryAt = System.currentTimeMillis();
                            SQUAD_LAST_KNOWN.put(peer.name, new SquadStatusEntry(peer.name, peer.health, peer.maxHealth, peer.totems, peer.armorStatus, "UNKNOWN", true, peer.lastTelemetryAt));
                        } catch (NumberFormatException ignored) { }
                    }
                } else if (line.startsWith("PEARL|")) {
                    String[] pearl = line.split("\\|", 7);
                    if (pearl.length == 7) {
                        String nextStatus = switch (pearl[1]) { case "READY", "EMPTY", "UNKNOWN" -> pearl[1]; default -> "UNKNOWN"; };
                        Vec3d nextPos = null;
                        if ("READY".equals(nextStatus)) {
                            try {
                                double x = Double.parseDouble(pearl[2]), y = Double.parseDouble(pearl[3]), z = Double.parseDouble(pearl[4]);
                                if (Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                                        && Math.abs(x) <= 30_000_000 && Math.abs(y) <= 4096 && Math.abs(z) <= 30_000_000)
                                    nextPos = new Vec3d(x, y, z);
                                else nextStatus = "UNKNOWN";
                            } catch (NumberFormatException ignored) { nextStatus = "UNKNOWN"; }
                        }
                        boolean candidateChanged = (peer.pearlPos == null) != (nextPos == null)
                                || (peer.pearlPos != null && nextPos != null && peer.pearlPos.squaredDistanceTo(nextPos) > 4.0);
                        boolean verificationContextChanged = !Objects.equals(peer.pearlStatus, nextStatus)
                                || candidateChanged || !Objects.equals(peer.pearlDimension, pearl[5])
                                || !Objects.equals(peer.pearlServerHash, pearl[6]);
                        if (verificationContextChanged) {
                            peer.remotePearlStatus = "UNKNOWN";
                            peer.lastRemotePearlAt = 0L;
                            if (peer.pearlTrajectoryExpected) {
                                peer.pearlTrajectoryStatus = "UNKNOWN";
                                peer.pearlTrajectoryPos = null;
                                peer.lastPearlTrajectoryAt = 0L;
                            }
                        }
                        peer.pearlStatus = nextStatus;
                        peer.pearlDimension = pearl[5];
                        peer.pearlServerHash = pearl[6];
                        peer.pearlPos = nextPos;
                        long pearlUpdateAt = System.currentTimeMillis();
                        peer.lastPearlAt = pearlUpdateAt;
                        if ("READY".equals(nextStatus)) {
                            peer.lastPearlReminderAt = 0L;
                        } else if ("EMPTY".equals(nextStatus) && peer.stasis != null
                                && pearlUpdateAt - peer.lastPearlReminderAt >= stasisWarningRepeatMillis) {
                            MinecraftClient pearlMc = MinecraftClient.getInstance();
                            boolean sameWorld = pearlMc != null && pearlMc.world != null
                                    && Objects.equals(peer.pearlDimension, pearlMc.world.getRegistryKey().getValue().toString())
                                    && Objects.equals(peer.pearlServerHash, pearlServerFingerprint(pearlMc));
                            if (sameWorld) {
                                peer.lastPearlReminderAt = pearlUpdateAt;
                                try {
                                    connection.writeLine("NOTICE|[AFP PEARL] Твоя стазис-камера пуста. Брось эндер-жемчуг обратно в камеру, чтобы Farex мог использовать её для спасения.");
                                } catch (Exception ignored) { }
                            }
                        }
                    }
                } else if (line.startsWith("PEARL_TRAJECTORY|") && peer.shareTelemetry) {
                    String[] trajectory = line.split("\\|", 12);
                    if (trajectory.length == 12) {
                        String nextStatus = switch (trajectory[1]) {
                            case "READY", "TRACKING", "EMPTY", "UNKNOWN" -> trajectory[1];
                            default -> "UNKNOWN";
                        };
                        Vec3d nextPos = null;
                        int flags = 0, bounceCount = 0;
                        long stableMillis = 0L;
                        double velocityY = 0.0;
                        boolean valid = true;
                        try {
                            if ("READY".equals(nextStatus) || "TRACKING".equals(nextStatus)) {
                                double x = Double.parseDouble(trajectory[2]);
                                double y = Double.parseDouble(trajectory[3]);
                                double z = Double.parseDouble(trajectory[4]);
                                if (Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                                        && Math.abs(x) <= 30_000_000 && Math.abs(y) <= 4096 && Math.abs(z) <= 30_000_000)
                                    nextPos = new Vec3d(x, y, z);
                                else valid = false;
                            }
                            flags = Integer.parseInt(trajectory[7]);
                            velocityY = Double.parseDouble(trajectory[8]);
                            stableMillis = Long.parseLong(trajectory[9]);
                            bounceCount = Integer.parseInt(trajectory[10]);
                            if (flags < 0 || flags > 7 || !Double.isFinite(velocityY) || Math.abs(velocityY) > 10.0
                                    || stableMillis < 0L || stableMillis > 60_000L || bounceCount < 0 || bounceCount > 100)
                                valid = false;
                            if ("READY".equals(nextStatus)
                                    && ((flags & 7) != 7 || bounceCount < 2 || stableMillis < 1500L || nextPos == null))
                                valid = false;
                            if ("TRACKING".equals(nextStatus) && nextPos == null) valid = false;
                        } catch (NumberFormatException ignored) { valid = false; }
                        String candidateId = trajectory[11];
                        if (nextPos == null ? !"-".equals(candidateId) : !candidateId.matches("[0-9a-fA-F-]{36}"))
                            valid = false;
                        boolean contextMatches = Objects.equals(trajectory[5], peer.pearlDimension)
                                && Objects.equals(trajectory[6], peer.pearlServerHash);
                        boolean statusMatches = switch (nextStatus) {
                            case "READY" -> "READY".equals(peer.pearlStatus) && peer.pearlPos != null
                                    && nextPos != null && peer.pearlPos.squaredDistanceTo(nextPos) <= 0.25;
                            case "EMPTY" -> "EMPTY".equals(peer.pearlStatus);
                            case "TRACKING", "UNKNOWN" -> "UNKNOWN".equals(peer.pearlStatus);
                            default -> false;
                        };
                        if (!contextMatches || !statusMatches) valid = false;
                        String acceptedCandidateId = valid ? candidateId : "-";
                        String acceptedTrajectoryStatus = valid ? nextStatus : "UNKNOWN";
                        if (!Objects.equals(peer.pearlTrajectoryCandidateId, acceptedCandidateId)
                                || !Objects.equals(peer.pearlTrajectoryStatus, acceptedTrajectoryStatus)) {
                            peer.remotePearlStatus = "UNKNOWN";
                            peer.lastRemotePearlAt = 0L;
                        }
                        peer.pearlTrajectoryExpected = true;
                        peer.pearlTrajectoryStatus = acceptedTrajectoryStatus;
                        peer.pearlTrajectoryPos = valid ? nextPos : null;
                        peer.pearlTrajectoryDimension = trajectory[5];
                        peer.pearlTrajectoryServerHash = trajectory[6];
                        peer.pearlTrajectoryFlags = flags;
                        peer.pearlTrajectoryVelocityY = velocityY;
                        peer.pearlTrajectoryStableMillis = stableMillis;
                        peer.pearlTrajectoryBounceCount = bounceCount;
                        peer.pearlTrajectoryCandidateId = acceptedCandidateId;
                        peer.lastPearlTrajectoryAt = System.currentTimeMillis();
                    }
                } else if (line.equals("AUTOBOT_CATALOG_GET")) {
                    sendAutoBotCatalog(connection);
                } else if (line.startsWith("AUTOBOT_SUBSCRIBE|")) {
                    String id = line.substring("AUTOBOT_SUBSCRIBE|".length());
                    synchronized (AUTOBOT_SKILLS) {
                        if (id.matches("[a-f0-9]{32}") && AUTOBOT_SKILLS.containsKey(id)) { peer.autoBotSubscriptions.add(id); connection.writeLine("AUTOBOT_SUBSCRIBED|" + id); }
                        else connection.writeLine("NOTICE|Навык не найден в каталоге Host.");
                    }
                } else if (line.startsWith("AUTOBOT_UNSUBSCRIBE|")) {
                    String id = line.substring("AUTOBOT_UNSUBSCRIBE|".length()); peer.autoBotSubscriptions.remove(id); connection.writeLine("AUTOBOT_UNSUBSCRIBED|" + id);
                } else if (line.startsWith("AUTOBOT_RUN|")) {
                    String id = line.substring("AUTOBOT_RUN|".length());
                    if (!id.matches("[a-f0-9]{32}") || !peer.autoBotSubscriptions.contains(id)) connection.writeLine("AUTOBOT_RUN_RESULT|" + id + "|DENIED");
                    else {
                        MinecraftClient mc = MinecraftClient.getInstance();
                        if (mc != null) mc.execute(() -> {
                            boolean accepted = startAutoBotPlayback(mc, id);
                            try { connection.writeLine("AUTOBOT_RUN_RESULT|" + id + "|" + (accepted ? "STARTED" : "BUSY")); } catch (Exception ignored) { }
                        });
                    }
                } else if (line.equals("PLAYERSINFO")) {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    if (mc != null) mc.execute(() -> sendPlayersInfo(connection));
                } else if (line.equals("HISTORY_GET")) {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    if (mc != null) mc.execute(() -> sendRescueHistory(connection));
                } else if (line.equals("ESCAPE") || line.startsWith("ESCAPE|")) {
                    if (peer.stasis == null) {
                        connection.writeLine("NOTICE|У вас не задана точка спасения. Наведитесь на люк, кнопку или рычаг и выполните /afp stasisat.");
                    } else {
                        Vec3d sourcePosition = null;
                        String sourceDimension = "unknown";
                        String trigger = "Запрос от клиента";
                        String[] escape = line.split("\\|", 6);
                        if (escape.length == 6) {
                            try {
                                double x = Double.parseDouble(escape[1]), y = Double.parseDouble(escape[2]), z = Double.parseDouble(escape[3]);
                                if (Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                                        && Math.abs(x) <= 30_000_000 && Math.abs(y) <= 4096 && Math.abs(z) <= 30_000_000) {
                                    sourcePosition = new Vec3d(x, y, z);
                                    if (escape[4].matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) sourceDimension = escape[4];
                                    if (!escape[5].isBlank()) trigger = escape[5].replace('|', '/').replace('\n', ' ').replace('\r', ' ');
                                }
                            } catch (NumberFormatException ignored) { }
                        }
                        connection.writeLine("RESCUE_HOLD|1");
                        boolean alreadyQueued = RESCUE_QUEUE.stream()
                                .anyMatch(request -> request.owner.equalsIgnoreCase(displayName));
                        boolean alreadyActive = rescueNavigation != null
                                && rescueNavigation.request.owner.equalsIgnoreCase(displayName);
                        if (!alreadyQueued && !alreadyActive)
                            RESCUE_QUEUE.add(new RescueRequest(displayName, peer.stasis, trigger, sourcePosition, sourceDimension));
                    }
                }
            }
        } catch (Exception e) { System.out.println(TAG + "peer disconnected: " + name + " (" + e.getMessage() + ")"); }
        finally {
            for (Map.Entry<String, ClientPeer> entry : PEERS.entrySet()) {
                if (entry.getValue().name.equals(name) && entry.getValue().connection == connection) PEERS.remove(entry.getKey());
            }
            SquadStatusEntry cached = SQUAD_LAST_KNOWN.get(name);
            if (cached != null) {
                SQUAD_LAST_KNOWN.put(name, cached.withOnline(false));
                saveSquadCache();
            }
            feedback("Отключился клиент: " + name, "gray");
        }
    }

    private static void connect(String host, int port, String password) {
        connect(host, port, password, true);
    }

    private static void connect(String host, int port, String password, boolean remember) {
        connect(host, port, password, remember, false);
    }

    private static void connect(String host, int port, String password, boolean remember, boolean manualCycle) {
        String playerName = currentPlayerName();
        if (HOST_RUNNING.get()) { feedback("Сначала останови Host командой /afp stop.", "red"); return; }
        String sessionId = "LAN|" + host.trim().toLowerCase(Locale.ROOT) + ":" + port;
        String hostDisplayName = DISCOVER_ENTRIES.stream().filter(e -> !e.relay && Objects.equals(e.address, host))
                .map(DiscoverEntry::name).findFirst().orElse(host);
        disconnectClientSession(sessionId, false);
        ClientHostSession session = new ClientHostSession(sessionId, hostDisplayName, "LAN", host + ":" + port, null, host, null);
        Set<String> storedSubscriptions = CLIENT_HOST_SUBSCRIPTIONS.get(sessionId);
        if (storedSubscriptions != null) session.subscriptions.addAll(storedSubscriptions);
        else if (CLIENT_HOST_SESSIONS.isEmpty()) session.subscriptions.addAll(AUTOBOT_SUBSCRIPTIONS);
        CLIENT_HOST_SESSIONS.put(sessionId, session);
        if (activeClientSessionId == null) activeClientSessionId = sessionId;
        if (remember) {
            savedRole = "LAN_CLIENT"; savedClientMode = "LAN"; savedClientAddress = host;
            savedClientLogin = playerName; savedClientPassword = password;
            savePersistentSettings();
        }
        final long generation = reconnectGeneration;
        Thread t = new Thread(() -> {
            while (generation == reconnectGeneration && !session.cancelled) {
                for (int attempt = 1; attempt <= reconnectAttempts && generation == reconnectGeneration && !session.cancelled; attempt++) {
                    TcpLineConnection transport = null;
                    boolean[] established = {false};
                    try {
                        Socket socket = new Socket();
                        socket.connect(new InetSocketAddress(host, port), 5000);
                        transport = new TcpLineConnection(socket);
                        LineConnection encrypted = new EncryptedLineConnection(transport, password);
                        session.connection = encrypted;
                        authenticateAndRunClient(encrypted, playerName, password,
                                "Подключено к LAN Host как " + playerName, host, null, host, null, established, session);
                    } catch (Exception e) {
                        if (!session.cancelled && (!established[0] || !manualCycle))
                            feedback("[LAN " + host + "] Соединение прервано: " + e.getMessage()
                                    + ((autoResumeClient || manualCycle) ? ". Повторное подключение..." : ". Автоповтор отключён."), "yellow");
                    } finally {
                        if (transport != null) transport.close();
                        session.connection = null;
                        session.authenticated = false;
                        if (Objects.equals(activeClientSessionId, session.id)) activateNextClientSession(session.id);
                    }
                    if (session.cancelled || generation != reconnectGeneration) return;
                    if (manualCycle || !autoResumeClient) break;
                    try { Thread.sleep(10000); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
                }
                if (manualCycle || !autoResumeClient || session.cancelled || generation != reconnectGeneration) return;
                try { Thread.sleep(reconnectIntervalMillis); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
            }
        }, "AFP-connect-" + host.replaceAll("[^A-Za-z0-9]", "_"));
        t.setDaemon(true); t.start();
    }

    private static void connectRelay(String room, String password) { connectRelay(room, password, true); }
    private static void connectRelay(String room, String password, boolean remember) { connectRelay(room, password, remember, false); }

    private static void connectRelay(String room, String password, boolean remember, boolean manualCycle) {
        String playerName = currentPlayerName();
        if (HOST_RUNNING.get()) { feedback("Сначала останови Host командой /afp stop.", "red"); return; }
        if (relayBaseUrl.isBlank()) { feedback("[Relay] Сначала настрой сервер: /afp relay set <https://server>", "red"); return; }
        final String relay = relayBaseUrl;
        String sessionId = "RELAY|" + relay.toLowerCase(Locale.ROOT) + "|" + room.toUpperCase(Locale.ROOT);
        String hostDisplayName = DISCOVER_ENTRIES.stream().filter(e -> e.relay && Objects.equals(e.room, room))
                .map(DiscoverEntry::name).findFirst().orElse("Комната " + room);
        disconnectClientSession(sessionId, false);
        ClientHostSession session = new ClientHostSession(sessionId, hostDisplayName, "RELAY", room, room, null, relay);
        if (CLIENT_HOST_SESSIONS.isEmpty()) session.subscriptions.addAll(AUTOBOT_SUBSCRIPTIONS);
        CLIENT_HOST_SESSIONS.put(sessionId, session);
        if (activeClientSessionId == null) activeClientSessionId = sessionId;
        if (remember) {
            savedRole = "CLIENT"; savedClientRoom = room; savedClientLogin = playerName;
            savedClientPassword = password; savedClientRelay = relay;
            savedClientMode = "RELAY"; savedClientAddress = null;
            savePersistentSettings();
        }
        final long generation = reconnectGeneration;
        Thread t = new Thread(() -> {
            while (generation == reconnectGeneration && !session.cancelled) {
                for (int attempt = 1; attempt <= reconnectAttempts && generation == reconnectGeneration && !session.cancelled; attempt++) {
                    RelayClientTransport transport = null;
                    boolean[] established = {false};
                    try {
                        relayBaseUrl = relay;
                        transport = new RelayClientTransport();
                        transport.connect(relayWebSocketUri("client", room, playerName));
                        LineConnection encrypted = new EncryptedLineConnection(transport, password);
                        session.connection = encrypted;
                        authenticateAndRunClient(encrypted, playerName, password,
                                "[Relay] Подключено к комнате " + room + " как " + playerName,
                                room, room, null, relay, established, session);
                    } catch (Exception e) {
                        if (!session.cancelled && (!established[0] || !manualCycle))
                            feedback("[Relay " + room + "] Соединение прервано: " + e.getMessage()
                                    + ((autoResumeClient || manualCycle) ? ". Повторное подключение..." : ". Автоповтор отключён."), "yellow");
                    } finally {
                        if (transport != null) transport.close();
                        session.connection = null;
                        session.authenticated = false;
                        if (Objects.equals(activeClientSessionId, session.id)) activateNextClientSession(session.id);
                    }
                    if (session.cancelled || generation != reconnectGeneration) return;
                    if (manualCycle || !autoResumeClient) break;
                    try { Thread.sleep(10000); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
                }
                if (manualCycle || !autoResumeClient || session.cancelled || generation != reconnectGeneration) return;
                try { Thread.sleep(reconnectIntervalMillis); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
            }
        }, "AFP-relay-connect-" + room);
        t.setDaemon(true); t.start();
    }

    private static void performHandshake(LineConnection connection, String login, String password) throws Exception {
        connection.writeLine("HELLO|" + login);
        String challenge = connection.readLine();
        if (challenge == null || challenge.equals("DENIED")) throw new IOException("Host отклонил подключение");
        String[] parts = challenge.split("\\|");
        if (parts.length != 3 || !parts[0].equals("CHALLENGE")) throw new IOException("Некорректный ответ Host");
        byte[] salt = Base64.getDecoder().decode(parts[1]), nonce = Base64.getDecoder().decode(parts[2]);
        connection.writeLine(Base64.getEncoder().encodeToString(hmac(derive(password.toCharArray(), salt), nonce)));
        if (!"WELCOME".equals(connection.readLine())) throw new IOException("Неверный пароль комнаты");
    }

    private static void authenticateAndRunClient(LineConnection connection, String login, String password, String successMessage,
                                                  String lastName, String lastRoom, String lastAddress, String lastRelayUrl,
                                                  boolean[] established, ClientHostSession session) throws Exception {
        session.connection = connection;
        session.authenticated = false;
        if (activeClientSessionId == null) activeClientSessionId = session.id;
        if (Objects.equals(activeClientSessionId, session.id)) {
            clientConnection = connection; connectedName = login; clientSessionAuthenticated = false;
        }
        try {
            performHandshake(connection, login, password);
            session.authenticated = true;
            established[0] = true;
            if (Objects.equals(activeClientSessionId, session.id)) {
                clientConnection = connection; connectedName = login; clientSessionAuthenticated = true;
                AUTOBOT_SUBSCRIPTIONS.clear(); AUTOBOT_SUBSCRIPTIONS.addAll(session.subscriptions);
            }
            refreshConnectedHostsScreen();
            lastConnectedHostName = lastName;
            lastConnectedRoom = lastRoom;
            lastConnectedAddress = lastAddress;
            lastConnectedRelayUrl = lastRelayUrl;
            savePersistentSettings();
            connection.setReadTimeout(0);
            connection.writeLine("SHARE|" + (squadTelemetrySharingEnabled ? "1" : "0"));
            if (Objects.equals(activeClientSessionId, session.id)) {
                sendSavedStasis(connection);
                requestActiveHostData(connection);
            }
            feedback(successMessage, "green");
            playAfpSound("CONNECTION");
            String line;
            while ((line = connection.readLine()) != null && !EOF.equals(line)) {
                boolean activeSession = Objects.equals(activeClientSessionId, session.id);
                if (!activeSession && !line.startsWith("PING|") && !"REAUTH".equals(line)) continue;
                if ("REAUTH".equals(line)) {
                    if (Objects.equals(activeClientSessionId, session.id)) clientSessionAuthenticated = false;
                    performHandshake(connection, login, password);
                    if (Objects.equals(activeClientSessionId, session.id)) {
                        clientSessionAuthenticated = true;
                        sendSavedStasis(connection);
                        requestActiveHostData(connection);
                    }
                    feedback("[Relay] Host вернулся — сессия восстановлена.", "green");
                    playAfpSound("CONNECTION");
                } else if (line.startsWith("PING|")) {
                    String[] ping = line.split("\\|", 3);
                    if (ping.length == 3 && ping[1].matches("\\d{1,17}") && ping[2].matches("\\d{1,5}"))
                        connection.writeLine("PONG|" + ping[1] + "|" + ping[2]);
                } else if (line.startsWith("HUD|")) {
                    String[] hud = line.split("\\|", 4);
                    if (hud.length == 4) {
                        String nextState = switch (hud[1]) { case "READY", "BUSY", "OFFLINE" -> hud[1]; default -> "OFFLINE"; };
                        try { tacticalHostPing = Math.max(0L, Math.min(60000L, Long.parseLong(hud[2]))); } catch (NumberFormatException ignored) { tacticalHostPing = -1L; }
                        try { tacticalHostRefreshMillis = Math.max(1000L, Math.min(10000L, Long.parseLong(hud[3]))); } catch (NumberFormatException ignored) { tacticalHostRefreshMillis = 2000L; }
                        String previousState = lastTacticalStateSound;
                        tacticalHostState = nextState;
                        tacticalLastStatusAt = System.currentTimeMillis();
                        if (!previousState.equals(nextState)) {
                            lastTacticalStateSound = nextState;
                            MinecraftClient mc = MinecraftClient.getInstance();
                            if (tacticalHudSoundsEnabled && mc != null) mc.execute(() -> {
                                if (mc.player != null) mc.player.playSound(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 0.45f,
                                        "READY".equals(nextState) ? 1.35f : "BUSY".equals(nextState) ? 0.85f : 0.55f);
                            });
                            String notice = switch (nextState) {
                                case "READY" -> "OFFLINE".equals(previousState) ? "Host переподключился и готов." : "Host готов к работе.";
                                case "BUSY" -> "OFFLINE".equals(previousState) ? "Host переподключился, сейчас занят спасением." : "Host занят: выполняется спасение.";
                                default -> "Host отключился или перестал отвечать.";
                            };
                            feedback(notice, "READY".equals(nextState) ? "green" : "BUSY".equals(nextState) ? "yellow" : "red");
                        }
                    }
                } else if (line.equals("HEALTH?")) {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    if (mc != null) mc.execute(() -> {
                        publishDoctorHealth(mc);
                        publishSquadTelemetry(mc);
                    });
                } else if (line.startsWith("RESCUE_HOLD|")) {
                    remoteRescueHold = line.endsWith("|1");
                } else if (line.startsWith("COOLDOWN|")) {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    String cooldownFrame = line;
                    if (mc != null) mc.execute(() -> applySharedHomeCooldown(cooldownFrame));
                } else if (line.startsWith("SQUAD|")) {
                    String[] fields = line.split("\\|", 8);
                    if (fields.length == 8) {
                        try {
                            SquadStatusEntry entry = new SquadStatusEntry(fields[1], Float.parseFloat(fields[2]), Float.parseFloat(fields[3]),
                                    Integer.parseInt(fields[4]), fields[5], fields[6], Boolean.parseBoolean(fields[7]), System.currentTimeMillis());
                            SQUAD_VIEW.put(entry.name(), entry);
                        } catch (NumberFormatException ignored) { }
                    }
                } else if (line.startsWith("AUTOBOT_CATALOG_BEGIN|")) {
                    AUTOBOT_REMOTE_CATALOG.clear(); autobotCatalogReceiving = true;
                } else if (line.startsWith("AUTOBOT_SKILL|") && autobotCatalogReceiving) {
                    String[] fields = line.split("\\|", 3);
                    if (fields.length == 3 && fields[1].matches("[a-f0-9]{32}")) try {
                        String name = new String(Base64.getUrlDecoder().decode(fields[2]), StandardCharsets.UTF_8);
                        if (!name.isBlank() && name.length() <= 48) AUTOBOT_REMOTE_CATALOG.put(fields[1], new AutoBotCatalogEntry(fields[1], name));
                    } catch (IllegalArgumentException ignored) { }
                } else if (line.equals("AUTOBOT_CATALOG_END")) {
                    autobotCatalogReceiving = false;
                    AUTOBOT_SUBSCRIPTIONS.removeIf(id -> !AUTOBOT_REMOTE_CATALOG.containsKey(id));
                    ClientHostSession activeHost = CLIENT_HOST_SESSIONS.get(activeClientSessionId);
                    if (activeHost != null) {
                        activeHost.subscriptions.clear(); activeHost.subscriptions.addAll(AUTOBOT_SUBSCRIPTIONS);
                        CLIENT_HOST_SUBSCRIPTIONS.put(activeHost.id, new HashSet<>(activeHost.subscriptions));
                    }
                    Set<String> subscribedAnywhere = new HashSet<>();
                    for (ClientHostSession hostSession : CLIENT_HOST_SESSIONS.values()) subscribedAnywhere.addAll(hostSession.subscriptions);
                    AUTOBOT_BIND_CODES.keySet().removeIf(id -> !subscribedAnywhere.contains(id));
                    AUTOBOT_BIND_MODIFIERS.keySet().removeIf(id -> !subscribedAnywhere.contains(id));
                    AUTOBOT_BIND_KEY_SEQUENCES.keySet().removeIf(id -> !subscribedAnywhere.contains(id));
                    AUTOBOT_BIND_PREVIOUS.keySet().removeIf(id -> !subscribedAnywhere.contains(id));
                    saveAutoBotData(); feedback("Каталог AutoBot получен: " + AUTOBOT_REMOTE_CATALOG.size() + " навыков.", "green");
                    MinecraftClient catalogClient = MinecraftClient.getInstance();
                    if (catalogClient != null) catalogClient.execute(() -> {
                        if (catalogClient.currentScreen instanceof AutoBotScreen screen) screen.refreshScreen();
                    });
                } else if (line.startsWith("AUTOBOT_SUBSCRIBED|")) {
                    String id = line.substring("AUTOBOT_SUBSCRIBED|".length());
                    MinecraftClient mc = MinecraftClient.getInstance();
                    if (mc != null) mc.execute(() -> {
                        if (AUTOBOT_REMOTE_CATALOG.containsKey(id)) {
                            AUTOBOT_SUBSCRIPTIONS.add(id);
                            ClientHostSession activeHost = CLIENT_HOST_SESSIONS.get(activeClientSessionId);
                            if (activeHost != null) activeHost.subscriptions.add(id);
                            saveAutoBotData();
                            feedback("Подписка на навык подтверждена Host.", "green");
                            if (mc.currentScreen instanceof AutoBotScreen screen) screen.refreshScreen();
                        }
                    });
                } else if (line.startsWith("AUTOBOT_UNSUBSCRIBED|")) {
                    String id = line.substring("AUTOBOT_UNSUBSCRIBED|".length());
                    MinecraftClient mc = MinecraftClient.getInstance();
                    if (mc != null) mc.execute(() -> {
                        AUTOBOT_SUBSCRIPTIONS.remove(id); AUTOBOT_BIND_CODES.remove(id); AUTOBOT_BIND_MODIFIERS.remove(id); AUTOBOT_BIND_KEY_SEQUENCES.remove(id); AUTOBOT_BIND_PREVIOUS.remove(id);
                        ClientHostSession activeHost = CLIENT_HOST_SESSIONS.get(activeClientSessionId);
                        if (activeHost != null) activeHost.subscriptions.remove(id);
                        saveAutoBotData(); feedback("Подписка отменена Host.", "yellow");
                        if (mc.currentScreen instanceof AutoBotScreen screen) screen.refreshScreen();
                    });
                } else if (line.startsWith("AUTOBOT_RUN_RESULT|")) {
                    String[] result = line.split("\\|", 3);
                    if (result.length == 3) feedback(switch (result[2]) { case "STARTED" -> "Host начал выполнять AutoBot."; case "BUSY" -> "Host занят другой задачей или выполняет навык."; default -> "Host отклонил запуск навыка."; }, "STARTED".equals(result[2]) ? "green" : "yellow");
                } else if (line.startsWith("HISTORY_BEGIN|")) {
                    incomingRescueHistory.clear();
                    rescueHistorySyncInProgress = true;
                } else if (line.startsWith("HISTORY_ENTRY|") && rescueHistorySyncInProgress) {
                    try {
                        String encoded = line.substring("HISTORY_ENTRY|".length());
                        String row = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
                        if (incomingRescueHistory.size() < 200) incomingRescueHistory.add(row);
                    } catch (IllegalArgumentException ignored) { }
                } else if (line.equals("HISTORY_END")) {
                    List<String> snapshot;
                    synchronized (incomingRescueHistory) { snapshot = new ArrayList<>(incomingRescueHistory); }
                    rescueHistorySyncInProgress = false;
                    MinecraftClient mc = MinecraftClient.getInstance();
                    if (mc != null) mc.execute(() -> saveSharedRescueHistory(snapshot));
                } else if (line.startsWith("NOTICE|")) {
                    String notice = line.substring(7);
                    if (notice.startsWith("[AFP PANIC]")) playAfpSound("PANIC");
                    feedback(notice, "aqua");
                }
                else if (line.equals("CLOSED")) { feedback("[Relay] Host закрыл комнату.", "yellow"); break; }
            }
        } finally {
            session.authenticated = false;
            if (clientConnection == connection) {
                clientConnection = null; connectedName = null; clientSessionAuthenticated = false;
                remoteRescueHold = false; tacticalHostState = "OFFLINE"; tacticalHostPing = -1L; tacticalLastStatusAt = 0L;
                activateNextClientSession(session.id);
            }
            connection.close();
        }
    }

    private static void requestActiveHostData(LineConnection connection) {
        connection.writeLine("AUTOBOT_CATALOG_GET");
        for (String subscribedSkillId : AUTOBOT_SUBSCRIPTIONS) connection.writeLine("AUTOBOT_SUBSCRIBE|" + subscribedSkillId);
    }

    private static void sendSavedStasis(LineConnection connection) {
        BlockPos pos = localStasis;
        if (pos != null) connection.writeLine("SET|" + pos.getX() + "|" + pos.getY() + "|" + pos.getZ());
    }

    private static void sendClient(String message) {
        ClientHostSession active = activeClientSessionId == null ? null : CLIENT_HOST_SESSIONS.get(activeClientSessionId);
        LineConnection connection = active != null && active.authenticated ? active.connection : clientConnection;
        if (connection != null) connection.writeLine(message);
    }

    private static void sendEscapeRequest(String reason) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayerEntity player = mc == null ? null : mc.player;
        if (player == null || mc.world == null) {
            sendClient("ESCAPE");
            return;
        }
        String trigger = reason == null ? "Запрос от клиента" : reason.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
        String dimension = mc.world.getRegistryKey().getValue().toString();
        sendClient(String.format(Locale.ROOT, "ESCAPE|%.3f|%.3f|%.3f|%s|%s",
                player.getX(), player.getY(), player.getZ(), dimension, trigger));
    }

    private static void registerLocationWatchdogFailure(String reason) {
        if (!locationWatchdogEnabled || !HOST_RUNNING.get()) return;
        long now = System.currentTimeMillis();
        // Dimension/world callbacks may repeat every client tick while a recovery is starting.
        // Count one failure per observation window, not dozens of identical alerts in a burst.
        if (lastLocationWatchdogFailureAt != 0L && now - lastLocationWatchdogFailureAt < 8000L) return;
        lastLocationWatchdogFailureAt = now;
        locationWatchdogNextRecoveryAt = Math.max(locationWatchdogNextRecoveryAt, now + 10_000L);
        locationWatchdogFailures++;
        if (locationWatchdogFailures >= 3) {
            broadcastHostAlert("ВОЗМОЖНАЯ АТАКА НА БАЗУ: Location Watchdog зафиксировал три последовательных сбоя восстановления. Последняя причина: " + reason + ".");
            locationWatchdogFailures = 0;
        }
    }

    private static Path rescueHistoryFile() { return FabricLoader.getInstance().getConfigDir().resolve("autofarexpull-history.log"); }

    private static void sendRescueHistory(LineConnection connection) {
        if (connection == null) return;
        try {
            Path file = rescueHistoryFile();
            List<String> rows = Files.exists(file)
                    ? new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8)) : new ArrayList<>();
            if (rows.size() > 200) rows = new ArrayList<>(rows.subList(rows.size() - 200, rows.size()));
            connection.writeLine("HISTORY_BEGIN|" + rows.size());
            for (String row : rows)
                connection.writeLine("HISTORY_ENTRY|" + Base64.getEncoder().encodeToString(row.getBytes(StandardCharsets.UTF_8)));
            connection.writeLine("HISTORY_END");
        } catch (Exception e) {
            System.out.println(TAG + "Could not send rescue history: " + e.getMessage());
        }
    }

    private static void saveSharedRescueHistory(List<String> rows) {
        try {
            List<String> safeRows = rows == null ? List.of() : rows.stream().filter(row -> row != null && !row.isBlank()).limit(200).toList();
            Path file = rescueHistoryFile();
            Files.createDirectories(file.getParent());
            Files.write(file, safeRows, StandardCharsets.UTF_8);
            lastRescueHistorySyncAt = System.currentTimeMillis();
            MinecraftClient mc = MinecraftClient.getInstance();
            if (mc != null && mc.currentScreen instanceof RescueHistoryScreen screen) screen.reloadEntries();
        } catch (Exception e) {
            System.out.println(TAG + "Could not save shared rescue history: " + e.getMessage());
        }
    }

    private static void requestSharedRescueHistory() {
        if (!HOST_RUNNING.get() && clientSessionAuthenticated && clientConnection != null) sendClient("HISTORY_GET");
    }

    private static void recordRescueHistory(MinecraftClient mc, RescueRequest request, String outcome) {
        if (request == null) return;
        if (outcome != null) {
            if (outcome.startsWith("START")) playAfpSound("PULL");
            else if (outcome.startsWith("SUCCESS")) playAfpSound("SUCCESS");
            else if (outcome.startsWith("FAILED") || outcome.startsWith("PARTIAL")) playAfpSound("FAILURE");
        }
        if (!rescueHistoryEnabled) return;
        try {
            Path file = rescueHistoryFile();
            List<String> rows = Files.exists(file) ? new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8)) : new ArrayList<>();
            String hostPosition = mc != null && mc.player != null ? String.format(Locale.ROOT, "%.2f,%.2f,%.2f", mc.player.getX(), mc.player.getY(), mc.player.getZ()) : "unknown";
            String rescuedPosition = request.sourcePosition() == null ? "unknown"
                    : String.format(Locale.ROOT, "%.2f,%.2f,%.2f", request.sourcePosition().x, request.sourcePosition().y, request.sourcePosition().z);
            if (request.sourcePosition() == null && "HOST".equalsIgnoreCase(request.owner) && mc != null && mc.player != null)
                rescuedPosition = hostPosition;
            if (request.sourcePosition() == null && !"HOST".equalsIgnoreCase(request.owner) && mc != null && mc.world != null) {
                for (var candidate : mc.world.getPlayers()) {
                    if (candidate.getName().getString().equalsIgnoreCase(request.owner)) {
                        rescuedPosition = String.format(Locale.ROOT, "%.2f,%.2f,%.2f", candidate.getX(), candidate.getY(), candidate.getZ());
                        break;
                    }
                }
            }
            String dimension = request.sourceDimension() != null && !"unknown".equals(request.sourceDimension())
                    ? request.sourceDimension()
                    : mc != null && mc.world != null ? mc.world.getRegistryKey().getValue().toString() : "unknown";
            String trigger = request.trigger == null ? "unknown" : request.trigger.replace('|', '/').replace('\n', ' ');
            String owner = request.owner == null ? "unknown"
                    : ("HOST".equalsIgnoreCase(request.owner) ? currentPlayerName() : request.owner).replace('|', '/').replace('\n', ' ');
            String result = outcome == null ? "unknown" : outcome.replace('|', '/').replace('\n', ' ');
            long now = System.currentTimeMillis();
            boolean updatedExisting = false;
            if (result.startsWith("START")) {
                rows.add(now + "|" + owner + "|trigger=" + trigger + "|host=" + hostPosition + "|rescued=" + rescuedPosition + "|stasis=" + request.pos.toShortString() + "|dimension=" + dimension + "|" + result);
            } else {
                for (int i = rows.size() - 1; i >= 0; i--) {
                    try {
                        RescueHistoryEntry previous = RescueHistoryEntry.parse(rows.get(i));
                        if (previous.owner().equalsIgnoreCase(owner) && previous.trigger().equals(trigger)
                                && previous.outcome().startsWith("START") && now - previous.timestamp() <= 300_000L) {
                            rows.set(i, previous.timestamp() + "|" + owner + "|trigger=" + trigger
                                    + "|host=" + previous.hostPosition() + "|rescued=" + previous.rescuedPosition()
                                    + "|stasis=" + previous.targetPosition() + "|dimension=" + previous.dimension() + "|" + result);
                            updatedExisting = true;
                            break;
                        }
                    } catch (RuntimeException ignored) { }
                }
                if (!updatedExisting) rows.add(now + "|" + owner + "|trigger=" + trigger + "|host=" + hostPosition + "|rescued=" + rescuedPosition + "|stasis=" + request.pos.toShortString() + "|dimension=" + dimension + "|" + result);
            }
            if (rows.size() > 200) rows = new ArrayList<>(rows.subList(rows.size() - 200, rows.size()));
            Files.createDirectories(file.getParent());
            Files.write(file, rows, StandardCharsets.UTF_8);
        } catch (Exception e) { System.out.println(TAG + "Could not write rescue history: " + e.getMessage()); }
    }
    private static void showRescueHistory() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return;
        mc.execute(() -> mc.setScreen(new RescueHistoryScreen(mc.currentScreen)));
    }

    private static void exportRescueHistory() {
        try {
            Path source = rescueHistoryFile();
            if (!Files.exists(source)) { feedback("История пока пуста — экспортировать нечего.", "yellow"); return; }
            Path target = FabricLoader.getInstance().getGameDir().resolve("autofarexpull-history-export.txt");
            Files.copy(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            feedback("История экспортирована: " + target.toAbsolutePath(), "green");
        } catch (Exception e) { feedback("Не удалось экспортировать историю: " + e.getMessage(), "red"); }
    }
    private static void clearRescueHistory() {
        try { Files.deleteIfExists(rescueHistoryFile()); feedback("История спасений очищена.", "green"); }
        catch (Exception e) { feedback("Не удалось очистить историю: " + e.getMessage(), "red"); }
    }
    private static String pearlServerFingerprint(MinecraftClient mc) {
        try {
            String server = mc == null || mc.getCurrentServerEntry() == null ? "singleplayer"
                    : mc.getCurrentServerEntry().address.trim().toLowerCase(Locale.ROOT);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(("AFP-PEARL-SERVER-v1|" + server).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { return "0".repeat(64); }
    }

    private static String scanLocalPearlStatus(MinecraftClient mc, ClientPlayerEntity player) {
        if (mc == null || mc.world == null || player == null || localStasis == null) return "UNKNOWN";
        if (!mc.world.isChunkLoaded(localStasis.getX() >> 4, localStasis.getZ() >> 4)) return "UNKNOWN";
        // A removed/replaced mechanism is not evidence that the pearl is missing.
        if (!isValidStasisBlock(mc.world.getBlockState(localStasis))) return "UNKNOWN";
        // A loaded chunk alone does not guarantee that the server is tracking entities
        // this far from the player; absence is only evidence when the chamber is nearby.
        if (player.getEntityPos().squaredDistanceTo(Vec3d.ofCenter(localStasis)) > 256.0) return "UNKNOWN";
        String currentServerHash = pearlServerFingerprint(mc);
        String currentDimension = mc.world.getRegistryKey().getValue().toString();
        if (localPearlCandidateId != null
                && (!Objects.equals(localPearlCandidateServerHash, currentServerHash)
                || !Objects.equals(localPearlCandidateDimension, currentDimension)
                || !Objects.equals(localPearlCandidateStasis, localStasis))) {
            localPearlCandidateId = null;
            localPearlCandidatePos = null;
            localPearlCandidateServerHash = null;
            localPearlCandidateDimension = null;
            localPearlCandidateStasis = null;
            localPearlStableSince = 0L;
            localPearlSawDescent = false;
            localPearlSawBubble = false;
            localPearlThrowDirectionValid = false;
            localPearlBounceCount = 0;
            localPearlPreviousVelocityY = 0.0;
            return "UNKNOWN";
        }
        Box search = Box.of(Vec3d.ofCenter(localStasis), 8.0, 8.0, 8.0);
        List<EnderPearlEntity> allPearls = mc.world.getEntitiesByClass(EnderPearlEntity.class, search, pearl -> true);
        boolean unresolvedOwner = false;
        List<EnderPearlEntity> owned = new ArrayList<>();
        for (EnderPearlEntity pearl : allPearls) {
            net.minecraft.entity.Entity owner = pearl.getOwner();
            if (owner == null) unresolvedOwner = true;
            else if (owner.getUuid().equals(player.getUuid())) owned.add(pearl);
        }
        if (owned.isEmpty()) {
            // Do not call the chamber EMPTY while the owner's pearl may still be in flight.
            // A loaded pearl near the player but outside the chamber keeps the state UNKNOWN.
            Box flightArea = Box.of(player.getEntityPos(), 256.0, 256.0, 256.0);
            List<EnderPearlEntity> nearbyFlight = mc.world.getEntitiesByClass(EnderPearlEntity.class, flightArea, pearl -> true);
            for (EnderPearlEntity inFlight : nearbyFlight) {
                net.minecraft.entity.Entity owner = inFlight.getOwner();
                if (owner == null) return "UNKNOWN";
                if (owner.getUuid().equals(player.getUuid())) {
                    // Keep the latest observed projectile position while it is outside
                    // the chamber. If it later disappears, this becomes the saved impact
                    // estimate shown in the reminder.
                    if (!inFlight.getUuid().equals(localPearlCandidateId)) {
                        localPearlCandidateId = inFlight.getUuid();
                        localPearlCandidatePos = inFlight.getEntityPos();
                        localPearlCandidateServerHash = currentServerHash;
                        localPearlCandidateDimension = currentDimension;
                        localPearlCandidateStasis = localStasis.toImmutable();
                        localPearlStableSince = System.currentTimeMillis();
                        localPearlSawDescent = false;
                        localPearlSawBubble = false;
                        localPearlBounceCount = 0;
                        localPearlPreviousVelocityY = inFlight.getVelocity().y;
                        Vec3d towardStasis = Vec3d.ofCenter(localStasis).subtract(player.getEyePos());
                        Vec3d throwVelocity = inFlight.getVelocity();
                        if (towardStasis.lengthSquared() <= 1.0) {
                            localPearlThrowDirectionValid = true;
                        } else if (throwVelocity.lengthSquared() > 0.01) {
                            Vec3d velocityDirection = throwVelocity.normalize();
                            Vec3d stasisDirection = towardStasis.normalize();
                            double alignment = velocityDirection.x * stasisDirection.x
                                    + velocityDirection.y * stasisDirection.y
                                    + velocityDirection.z * stasisDirection.z;
                            localPearlThrowDirectionValid = alignment >= 0.15;
                        } else {
                            localPearlThrowDirectionValid = false;
                        }
                    } else {
                        localPearlCandidatePos = inFlight.getEntityPos();
                    }
                    return "UNKNOWN";
                }
            }
            if (localPearlCandidatePos != null && localPearlCandidateId != null
                    && Objects.equals(localPearlCandidateServerHash, currentServerHash)
                    && Objects.equals(localPearlCandidateDimension, currentDimension)
                    && Objects.equals(localPearlCandidateStasis, localStasis)) {
                lastPearlStasisPosition = localPearlCandidatePos;
                lastPearlStasisDimension = currentDimension;
                lastPearlStasisServerHash = currentServerHash;
                lastPearlStasisAt = System.currentTimeMillis();
                savePersistentSettings();
            }
            localPearlCandidateId = null; localPearlCandidatePos = null; localPearlStableSince = 0L;
            localPearlCandidateServerHash = null; localPearlCandidateDimension = null; localPearlCandidateStasis = null;
            localPearlSawDescent = false; localPearlSawBubble = false; localPearlThrowDirectionValid = false;
            localPearlBounceCount = 0; localPearlPreviousVelocityY = 0.0;
            // The configured mechanism itself is still present, the chunk is loaded,
            // the owner has no pearl in flight, and the chamber is within entity-tracking
            // range. Do not require a bubble column: valid stasis setups can use different
            // neighboring block arrangements, and that extra check suppressed reminders.
            return unresolvedOwner ? "UNKNOWN" : "EMPTY";
        }
        EnderPearlEntity pearl = owned.stream().min(Comparator.comparingDouble(e -> e.squaredDistanceTo(Vec3d.ofCenter(localStasis)))).orElse(null);
        if (pearl == null) return "UNKNOWN";
        Vec3d pos = pearl.getEntityPos();
        long now = System.currentTimeMillis();
        if (!pearl.getUuid().equals(localPearlCandidateId)) {
            localPearlCandidateId = pearl.getUuid(); localPearlCandidatePos = pos;
            localPearlCandidateServerHash = currentServerHash;
            localPearlCandidateDimension = currentDimension;
            localPearlCandidateStasis = localStasis.toImmutable();
            localPearlStableSince = now; localPearlSawDescent = false; localPearlSawBubble = false;
            // A pearl first observed inside the exact chamber is already localized;
            // the following descent/bubble/bounce/stability checks still gate READY.
            localPearlThrowDirectionValid = true;
            localPearlBounceCount = 0; localPearlPreviousVelocityY = pearl.getVelocity().y;
        } else {
            double velocityY = pearl.getVelocity().y;
            if (Math.hypot(pos.x - localPearlCandidatePos.x, pos.z - localPearlCandidatePos.z) > 0.12) {
                localPearlStableSince = now;
                localPearlSawBubble = false;
                localPearlSawDescent = false;
                localPearlBounceCount = 0;
            }
            if (velocityY < -0.015) localPearlSawDescent = true;
            BlockPos pearlBlock = BlockPos.ofFloored(pos);
            boolean inBubble = mc.world.getBlockState(pearlBlock).isOf(Blocks.BUBBLE_COLUMN)
                    || mc.world.getBlockState(pearlBlock.down()).isOf(Blocks.BUBBLE_COLUMN)
                    || mc.world.getBlockState(pearlBlock.up()).isOf(Blocks.BUBBLE_COLUMN);
            if (inBubble) {
                localPearlSawBubble = true;
                double previousY = localPearlPreviousVelocityY;
                if ((previousY > 0.015 && velocityY < -0.015)
                        || (previousY < -0.015 && velocityY > 0.015)) localPearlBounceCount++;
            }
            localPearlPreviousVelocityY = velocityY;
            localPearlCandidatePos = pos;
        }
        boolean ready = localPearlThrowDirectionValid && localPearlSawDescent && localPearlSawBubble
                && localPearlBounceCount >= 2 && now - localPearlStableSince >= 1500L;
        if (ready && (lastPearlStasisPosition == null
                || !Objects.equals(lastPearlStasisDimension, mc.world.getRegistryKey().getValue().toString())
                || !Objects.equals(lastPearlStasisServerHash, pearlServerFingerprint(mc))
                || lastPearlStasisPosition.squaredDistanceTo(pos) > 0.25)) {
            lastPearlStasisPosition = pos;
            lastPearlStasisDimension = mc.world.getRegistryKey().getValue().toString();
            lastPearlStasisServerHash = pearlServerFingerprint(mc);
            lastPearlStasisAt = now;
            savePersistentSettings();
        }
        return ready ? "READY" : "UNKNOWN";
    }

    private static void publishLocalPearlStatus(MinecraftClient mc, ClientPlayerEntity player) {
        String status = localPearlStatus;
        String dimension = mc == null || mc.world == null ? "unknown" : mc.world.getRegistryKey().getValue().toString();
        String serverHash = pearlServerFingerprint(mc);
        Vec3d pos = localPearlCandidatePos;
        if (!"READY".equals(status) || pos == null) {
            sendClient("PEARL|" + status + "|0|0|0|" + dimension + "|" + serverHash);
        } else {
            sendClient(String.format(Locale.ROOT, "PEARL|READY|%.3f|%.3f|%.3f|%s|%s", pos.x, pos.y, pos.z, dimension, serverHash));
        }
        String trajectoryStatus = pos == null ? status : ("READY".equals(status) ? "READY" : "TRACKING");
        int flags = (localPearlSawDescent ? 1 : 0) | (localPearlSawBubble ? 2 : 0)
                | (localPearlThrowDirectionValid ? 4 : 0);
        long stableMillis = localPearlStableSince <= 0L ? 0L
                : Math.max(0L, Math.min(60_000L, System.currentTimeMillis() - localPearlStableSince));
        double velocityY = pos == null ? 0.0 : localPearlPreviousVelocityY;
        int bounceCount = pos == null ? 0 : Math.max(0, Math.min(100, localPearlBounceCount));
        String candidateId = pos == null || localPearlCandidateId == null ? "-" : localPearlCandidateId.toString();
        sendClient(String.format(Locale.ROOT,
                "PEARL_TRAJECTORY|%s|%.3f|%.3f|%.3f|%s|%s|%d|%.4f|%d|%d|%s",
                trajectoryStatus, pos == null ? 0.0 : pos.x, pos == null ? 0.0 : pos.y,
                pos == null ? 0.0 : pos.z, dimension, serverHash, flags, velocityY, stableMillis, bounceCount, candidateId));
    }

    private static String remotePearlVerification(ClientPeer peer) {
        return peer != null && peer.lastRemotePearlAt > 0L
                && System.currentTimeMillis() - peer.lastRemotePearlAt <= 5000L
                ? peer.remotePearlStatus : "UNKNOWN";
    }

    private static void requestRemotePearlObserver(MinecraftClient mc, ClientPeer peer) {
        RelayHostTransport relay = relayHostTransport;
        if (mc == null || mc.world == null || peer == null || peer.stasis == null || relay == null
                || hostRelayRoom == null || !HOST_RUNNING.get()
                || (!"READY".equals(peer.pearlStatus) && !"EMPTY".equals(peer.pearlStatus))) return;
        long now = System.currentTimeMillis();
        PearlObserverQuery existing = PEARL_OBSERVER_QUERIES.get(peer.name);
        if (existing != null && now - existing.startedAt <= 5000L) return;
        if (now - lastPearlObserverQueryAt.getOrDefault(peer.name, 0L) < 10_000L
                || now - lastPearlObserverQueryGlobalAt < 5000L) return;
        String scope = relayServerScopeHash();
        String serverHash = pearlServerFingerprint(mc);
        String dimension = mc.world.getRegistryKey().getValue().toString();
        if (scope == null || !serverHash.equals(peer.pearlServerHash) || !dimension.equals(peer.pearlDimension)) return;
        Set<String> observers = relay.busPeerRooms();
        if (observers.isEmpty()) return;
        String queryId = UUID.randomUUID().toString().replace("-", "");
        String candidateId = peer.pearlTrajectoryExpected ? peer.pearlTrajectoryCandidateId : "-";
        PearlObserverQuery query = new PearlObserverQuery(queryId, peer.name, scope, serverHash, dimension,
                peer.pearlStatus, peer.stasis, peer.pearlPos, candidateId, now, observers);
        PEARL_OBSERVER_QUERIES.put(peer.name, query);
        lastPearlObserverQueryAt.put(peer.name, now);
        lastPearlObserverQueryGlobalAt = now;
        BlockPos candidateBlock = peer.pearlPos == null ? null : BlockPos.ofFloored(peer.pearlPos);
        String payload = "AFP_PEARL_OBSERVER_DISCOVER_V1|" + now + "|" + scope + "|" + serverHash
                + "|" + queryId + "|" + hostRelayRoom + "|" + dimension + "|"
                + (peer.stasis.getX() >> 4) + "|" + (peer.stasis.getZ() >> 4) + "|" + peer.stasis.getY() + "|"
                + (candidateBlock == null ? -1 : candidateBlock.getX() >> 4) + "|"
                + (candidateBlock == null ? -1 : candidateBlock.getZ() >> 4) + "|"
                + (candidateBlock != null) + "|" + peer.stasis.getX() + "|" + peer.stasis.getZ();
        relay.publishGlobalEvent(queryId, payload);
    }

    private static String verifyPeerPearl(MinecraftClient mc, ClientPeer peer) {
        if (mc == null || mc.world == null || peer == null || peer.pearlStatus == null) return "UNKNOWN";
        long now = System.currentTimeMillis();
        if (now - peer.lastPearlAt > 5000L) return "UNKNOWN";
        if (peer.pearlTrajectoryExpected) {
            if (peer.lastPearlTrajectoryAt == 0L || now - peer.lastPearlTrajectoryAt > 5000L) return "UNKNOWN";
            if (!Objects.equals(peer.pearlTrajectoryDimension, peer.pearlDimension)
                    || !Objects.equals(peer.pearlTrajectoryServerHash, peer.pearlServerHash)) return "UNKNOWN";
            if ("READY".equals(peer.pearlStatus)
                    && (!"READY".equals(peer.pearlTrajectoryStatus) || peer.pearlTrajectoryPos == null
                    || peer.pearlPos == null || peer.pearlTrajectoryPos.squaredDistanceTo(peer.pearlPos) > 0.25
                    || (peer.pearlTrajectoryFlags & 7) != 7 || peer.pearlTrajectoryBounceCount < 2
                    || peer.pearlTrajectoryStableMillis < 1500L)) return "UNKNOWN";
            if ("EMPTY".equals(peer.pearlStatus) && !"EMPTY".equals(peer.pearlTrajectoryStatus)) return "UNKNOWN";
        }
        if (!mc.world.getRegistryKey().getValue().toString().equals(peer.pearlDimension)) return "UNKNOWN";
        if (!pearlServerFingerprint(mc).equals(peer.pearlServerHash)) return "UNKNOWN";
        if (peer.stasis == null) return "UNKNOWN";
        boolean stasisLoaded = mc.world.isChunkLoaded(peer.stasis.getX() >> 4, peer.stasis.getZ() >> 4);
        boolean candidateLoaded = peer.pearlPos == null
                || mc.world.isChunkLoaded(BlockPos.ofFloored(peer.pearlPos).getX() >> 4, BlockPos.ofFloored(peer.pearlPos).getZ() >> 4);
        if (!stasisLoaded || !candidateLoaded) {
            String remote = remotePearlVerification(peer);
            if (!"UNKNOWN".equals(remote)) return remote;
            requestRemotePearlObserver(mc, peer);
            return "UNKNOWN";
        }
        if (!isValidStasisBlock(mc.world.getBlockState(peer.stasis))) return "UNKNOWN";
        if ("EMPTY".equals(peer.pearlStatus)) {
            if (mc.player == null || mc.player.getEntityPos().squaredDistanceTo(Vec3d.ofCenter(peer.stasis)) > 256.0)
                return "UNKNOWN";
            Box chamber = Box.of(Vec3d.ofCenter(peer.stasis), 8.0, 8.0, 8.0);
            List<EnderPearlEntity> chamberPearls = mc.world.getEntitiesByClass(EnderPearlEntity.class, chamber, pearl -> true);
            boolean unresolvedOwner = false;
            for (EnderPearlEntity pearl : chamberPearls) {
                net.minecraft.entity.Entity owner = pearl.getOwner();
                if (owner == null) unresolvedOwner = true;
                else if (owner.getName().getString().equalsIgnoreCase(peer.name)) return "READY";
            }
            return unresolvedOwner ? "UNKNOWN" : "EMPTY";
        }
        if (!"READY".equals(peer.pearlStatus) || peer.pearlPos == null) return "UNKNOWN";
        if (peer.pearlPos.squaredDistanceTo(Vec3d.ofCenter(peer.stasis)) > 64.0) return "UNKNOWN";
        BlockPos candidate = BlockPos.ofFloored(peer.pearlPos);
        if (!hasStasisBubbleColumn(mc.world, candidate, 1)) return "UNKNOWN";
        Box exact = Box.of(peer.pearlPos, 1.5, 1.5, 1.5);
        List<EnderPearlEntity> matches = mc.world.getEntitiesByClass(EnderPearlEntity.class, exact, pearl -> {
            net.minecraft.entity.Entity owner = pearl.getOwner();
            return owner != null && owner.getName().getString().equalsIgnoreCase(peer.name)
                    && pearl.getEntityPos().squaredDistanceTo(peer.pearlPos) <= 0.75
                    && (!peer.pearlTrajectoryExpected || pearl.getUuid().toString().equals(peer.pearlTrajectoryCandidateId));
        });
        return matches.isEmpty() ? "UNKNOWN" : "READY";
    }

    private static void sendSquadEntry(LineConnection connection, SquadStatusEntry entry) {
        if (connection == null || entry == null) return;
        connection.writeLine("SQUAD|" + entry.name() + "|" + entry.health() + "|" + entry.maxHealth() + "|" + entry.totems()
                + "|" + entry.armor() + "|" + entry.pearl() + "|" + entry.online());
    }

    private static void refreshLocalSquadView() {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayerEntity host = mc == null ? null : mc.player;
        int hostTotems = 0;
        if (host != null) for (int i = 0; i < host.getInventory().size(); i++) {
            ItemStack stack = host.getInventory().getStack(i);
            if (stack.isOf(Items.TOTEM_OF_UNDYING)) hostTotems += stack.getCount();
        }
        SQUAD_VIEW.put(currentPlayerName(), new SquadStatusEntry(currentPlayerName(),
                host == null ? -1.0f : host.getHealth(), host == null ? -1.0f : host.getMaxHealth(),
                host == null ? 0 : hostTotems, host == null ? "UNKNOWN" : localArmorStatus(host),
                host == null ? "UNKNOWN" : localPearlStatus, true, System.currentTimeMillis()));
        for (ClientPeer peer : PEERS.values()) {
            long now = System.currentTimeMillis();
            boolean fresh = peer.lastTelemetryAt > 0L && now - peer.lastTelemetryAt <= 10000L;
            String armor = fresh ? peer.armorStatus : "UNKNOWN";
            String pearl = verifyPeerPearl(mc, peer);
            SquadStatusEntry entry = new SquadStatusEntry(peer.name, fresh ? peer.health : -1.0f,
                    fresh ? peer.maxHealth : -1.0f, fresh ? peer.totems : 0, armor, pearl, true, peer.lastTelemetryAt);
            SQUAD_LAST_KNOWN.put(peer.name, entry);
            SQUAD_VIEW.put(peer.name, entry);
        }
        for (SquadStatusEntry entry : SQUAD_LAST_KNOWN.values()) {
            if (!entry.online()) SQUAD_VIEW.put(entry.name(), entry);
        }
    }

    private static void sendPlayersInfo(LineConnection connection) {
        if (connection == null) return;
        refreshLocalSquadView();
        for (SquadStatusEntry entry : SQUAD_VIEW.values()) sendSquadEntry(connection, entry);
    }

    private static String localArmorStatus(ClientPlayerEntity player) {
        if (player == null) return "UNKNOWN";
        long now = System.currentTimeMillis();
        if (brokenArmorMask != 0 && brokenArmorDetectedAt > 0L && now - brokenArmorDetectedAt >= 180_000L) {
            brokenArmorMask = 0;
            brokenArmorDetectedAt = 0L;
        }
        if (brokenArmorMask != 0) {
            boolean replacementDetected = true;
            for (int slot = 0; slot < 4; slot++) if ((brokenArmorMask & (1 << slot)) != 0
                    && player.getEquippedStack(ARMOR_SLOTS[slot]).isEmpty()) replacementDetected = false;
            if (replacementDetected) { brokenArmorMask = 0; brokenArmorDetectedAt = 0L; }
            else return "Сломана";
        }
        int present = 0; double worst = 1.0;
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack stack = player.getEquippedStack(slot);
            if (stack == null || stack.isEmpty()) continue;
            present++;
            if (stack.getMaxDamage() > 0) worst = Math.min(worst, 1.0 - (double) stack.getDamage() / stack.getMaxDamage());
        }
        if (present == 0) return "Нету";
        if (present < ARMOR_SLOTS.length) return "Плохо";
        if (worst <= 0.0) return "Сломана";
        if (worst < 0.30) return "Плохо";
        if (worst < 0.55) return "С повреждениями";
        if (worst < 0.80) return "В норме";
        return "Отлично";
    }

    private static void playAfpSound(String event) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!afpSoundsEnabled || mc == null || mc.player == null || event == null) return;
        mc.execute(() -> {
            if (!afpSoundsEnabled || mc.player == null) return;
            float volume = afpSoundVolume;
            float pitchScale = afpSoundPitchMultiplier;
            switch (event) {
                case "PULL" -> { if (soundPullEnabled) mc.player.playSound(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), volume, 0.95f * pitchScale); }
                case "SUCCESS" -> { if (soundSuccessEnabled) mc.player.playSound(SoundEvents.ENTITY_PLAYER_LEVELUP, volume, 1.15f * pitchScale); }
                case "FAILURE" -> { if (soundFailureEnabled) mc.player.playSound(SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), volume, 0.65f * pitchScale); }
                case "CONNECTION" -> { if (soundConnectionEnabled) mc.player.playSound(SoundEvents.BLOCK_BEACON_ACTIVATE, volume, 1.0f * pitchScale); }
                case "PANIC" -> { if (soundPanicEnabled) mc.player.playSound(SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), volume, 0.55f * pitchScale); }
                case "STASIS" -> { if (soundStasisEnabled) mc.player.playSound(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), volume, 0.7f * pitchScale); }
                case "UI" -> { if (soundUiEnabled) mc.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), volume, 1.0f * pitchScale); }
                case "RECOVERY" -> { if (soundRecoveryEnabled) mc.player.playSound(SoundEvents.ENTITY_ENDERMAN_TELEPORT, volume, 1.0f * pitchScale); }
                default -> { }
            }
        });
    }

    private static void broadcastHostAlert(String message) {
        broadcastHostAlert(message, true);
    }

    private static void broadcastHostAlertFromRelay(String message) {
        broadcastHostAlert(message, false);
    }

    private static void broadcastHostAlert(String message, boolean publishRelay) {
        if (!HOST_RUNNING.get()) return;
        playAfpSound("PANIC");
        String raw = message == null ? "ТАКТИЧЕСКАЯ ТРЕВОГА" : message.replace('|', '/').replace('\n', ' ');
        String safe = raw.substring(0, Math.min(240, raw.length()));
        for (ClientPeer peer : PEERS.values()) {
            try { peer.connection.writeLine("NOTICE|[AFP PANIC] " + safe); } catch (Exception ignored) { }
        }
        feedback("[PANIC] " + safe, "red");
        if (publishRelay) {
            RelayHostTransport relay = relayHostTransport;
            String scope = relayServerScopeHash();
            if (relay != null && scope != null && hostRelayRoom != null) {
                String source = currentPlayerName().replaceAll("[^A-Za-z0-9_.-]", "_");
                String eventType = safe.contains("потерял здоровье") ? "DAMAGE"
                        : safe.contains("исчез блок") ? "BLOCK_BREAK"
                        : safe.toLowerCase(Locale.ROOT).contains("ручная тактическая тревога") ? "MANUAL"
                        : safe.contains("Location Watchdog") || safe.contains("Farex трижды") ? "WATCHDOG" : "GENERAL";
                String payload = "AFP_PANIC_V1|" + System.currentTimeMillis() + "|" + scope
                        + "|" + source + "|" + eventType + "|" + safe;
                String eventId = UUID.randomUUID().toString().replace("-", "");
                relay.publishGlobalEvent(eventId, payload);
            }
        }
    }

    public static void onServerBlockBreakingProgress(int entityId, BlockPos pos, int progress) {
        if (progress != 9 || pos == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return;
        mc.execute(() -> {
            if (!HOST_RUNNING.get() || !panicLockdownEnabled || !panicBlockBreakAlertsEnabled
                    || mc.player == null || mc.world == null
                    || !mc.world.isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4)) return;
            if (hostAnchor == null || hostAnchorDimension == null
                    || !hostAnchorDimension.equals(mc.world.getRegistryKey())
                    || hostAnchor.squaredDistanceTo(Vec3d.ofCenter(pos)) > 256.0) return;
            if (entityId == mc.player.getId()) return;
            var entity = mc.world.getEntityById(entityId);
            final String name;
            final boolean teammate;
            if (entity instanceof PlayerEntity breaker) {
                if (breaker.getUuid().equals(mc.player.getUuid())) return;
                String candidateName = breaker.getGameProfile().name();
                name = candidateName == null || candidateName.isBlank()
                        ? breaker.getName().getString() : candidateName;
                teammate = PEERS.values().stream().anyMatch(peer -> peer.name.equalsIgnoreCase(name));
            } else {
                name = "unknown";
                teammate = false;
            }
            long now = System.currentTimeMillis();
            PENDING_PANIC_BLOCK_BREAKS.entrySet().removeIf(entry -> now - entry.getValue().observedAt > 2500L);
            if (PENDING_PANIC_BLOCK_BREAKS.size() >= 64) {
                BlockPos oldest = PENDING_PANIC_BLOCK_BREAKS.entrySet().stream()
                        .min(Comparator.comparingLong(entry -> entry.getValue().observedAt))
                        .map(Map.Entry::getKey).orElse(null);
                if (oldest != null) PENDING_PANIC_BLOCK_BREAKS.remove(oldest);
            }
            BlockPos immutablePos = pos.toImmutable();
            PendingBlockBreak existing = PENDING_PANIC_BLOCK_BREAKS.get(immutablePos);
            if (existing != null && !existing.playerName.equalsIgnoreCase(name)) {
                PENDING_PANIC_BLOCK_BREAKS.put(immutablePos,
                        new PendingBlockBreak("unknown", false, now, true));
            } else if (existing == null || !existing.ambiguous) {
                PENDING_PANIC_BLOCK_BREAKS.put(immutablePos,
                        new PendingBlockBreak(name, teammate, now, false));
            }
        });
    }

    public static void onServerBlockUpdate(BlockPos pos, boolean isAir) {
        if (pos == null) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null) return;
        mc.execute(() -> {
            PendingBlockBreak pending = PENDING_PANIC_BLOCK_BREAKS.remove(pos);
            if (pending == null || !isAir || !HOST_RUNNING.get() || !panicLockdownEnabled
                    || !panicBlockBreakAlertsEnabled || pending.teammate || pending.ambiguous
                    || mc.player == null || mc.world == null || hostAnchorDimension == null
                    || !hostAnchorDimension.equals(mc.world.getRegistryKey())) return;
            long now = System.currentTimeMillis();
            if (now - pending.observedAt > 2500L || now - lastPanicBlockAlertAt < 2000L) return;
            String dedupeKey = pending.playerName.toLowerCase(Locale.ROOT) + "|" + pos.asLong();
            Long previous = PANIC_BLOCK_ALERT_HISTORY.get(dedupeKey);
            if (previous != null && now - previous < 10_000L) return;
            PANIC_BLOCK_ALERT_HISTORY.put(dedupeKey, now);
            PANIC_BLOCK_ALERT_HISTORY.entrySet().removeIf(entry -> now - entry.getValue() > 30_000L);
            if (PANIC_BLOCK_ALERT_HISTORY.size() > 128) PANIC_BLOCK_ALERT_HISTORY.clear();
            lastPanicBlockAlertAt = now;
            String attribution = "unknown".equals(pending.playerName)
                    ? "Источник не определён: сервер не предоставил видимого игрока для этой анимации."
                    : "Minecraft связал финальную стадию разрушения с игроком " + pending.playerName
                            + "; это атрибуция игровой анимации, а не доказательство намеренной атаки.";
            broadcastHostAlert("ТРЕВОГА: рядом с точкой Host исчез блок " + pos.toShortString() + ". " + attribution);        });    }
    private static void disconnect() {
        reconnectGeneration++;
        ClientHostSession active = activeClientSessionId == null ? null : CLIENT_HOST_SESSIONS.get(activeClientSessionId);
        if (active != null) {
            active.subscriptions.clear();
            active.subscriptions.addAll(AUTOBOT_SUBSCRIPTIONS);
            CLIENT_HOST_SUBSCRIPTIONS.put(active.id, new HashSet<>(active.subscriptions));
        }
        for (ClientHostSession session : CLIENT_HOST_SESSIONS.values()) {
            session.cancelled = true;
            if (session.connection != null) session.connection.close();
        }
        CLIENT_HOST_SESSIONS.clear();
        activeClientSessionId = null;
        clientConnection = null; connectedName = null; clientSessionAuthenticated = false;
        remoteRescueHold = false; AUTOBOT_REMOTE_CATALOG.clear(); SQUAD_VIEW.clear();
    }

    private static void disconnectClientSession(String id, boolean announce) {
        ClientHostSession session = CLIENT_HOST_SESSIONS.get(id);
        if (session == null) return;
        if (Objects.equals(activeClientSessionId, id)) { session.subscriptions.clear(); session.subscriptions.addAll(AUTOBOT_SUBSCRIPTIONS); }
        CLIENT_HOST_SUBSCRIPTIONS.put(id, new HashSet<>(session.subscriptions));
        CLIENT_HOST_SESSIONS.remove(id);
        session.cancelled = true;
        if (session.connection != null) session.connection.close();
        if (Objects.equals(activeClientSessionId, id)) {
            activeClientSessionId = null;
            clientConnection = null; connectedName = null; clientSessionAuthenticated = false;
            remoteRescueHold = false; AUTOBOT_REMOTE_CATALOG.clear(); SQUAD_VIEW.clear();
            AUTOBOT_SUBSCRIPTIONS.clear();
            activateNextClientSession(null);
        }
        if (announce) feedback("Сессия Host отключена: " + session.displayName, "yellow");
        refreshConnectedHostsScreen();
    }

    private static void activateNextClientSession(String excludedId) {
        ClientHostSession previous = activeClientSessionId == null ? null : CLIENT_HOST_SESSIONS.get(activeClientSessionId);
        if (previous != null) {
            previous.subscriptions.clear(); previous.subscriptions.addAll(AUTOBOT_SUBSCRIPTIONS);
            CLIENT_HOST_SUBSCRIPTIONS.put(previous.id, new HashSet<>(previous.subscriptions));
        }
        ClientHostSession next = CLIENT_HOST_SESSIONS.values().stream()
                .filter(s -> s.authenticated && !s.cancelled && !Objects.equals(s.id, excludedId))
                .sorted(Comparator.comparing(s -> s.displayName.toLowerCase(Locale.ROOT))).findFirst().orElse(null);
        if (next != null) activateClientSession(next.id);
        else {
            activeClientSessionId = null; clientConnection = null; connectedName = null; clientSessionAuthenticated = false;
        }
        refreshConnectedHostsScreen();
    }

    private static void activateClientSession(String id) {
        ClientHostSession session = CLIENT_HOST_SESSIONS.get(id);
        if (session == null || !session.authenticated || session.cancelled || session.connection == null) {
            feedback("Этот Host сейчас не подключён.", "yellow"); return;
        }
        ClientHostSession previous = activeClientSessionId == null ? null : CLIENT_HOST_SESSIONS.get(activeClientSessionId);
        if (previous != null && previous != session) {
            previous.subscriptions.clear(); previous.subscriptions.addAll(AUTOBOT_SUBSCRIPTIONS);
            CLIENT_HOST_SUBSCRIPTIONS.put(previous.id, new HashSet<>(previous.subscriptions));
        }
        activeClientSessionId = id;
        AUTOBOT_SUBSCRIPTIONS.clear(); AUTOBOT_SUBSCRIPTIONS.addAll(session.subscriptions);
        CLIENT_HOST_SUBSCRIPTIONS.put(session.id, new HashSet<>(session.subscriptions));
        clientConnection = session.connection;
        connectedName = session.displayName;
        clientSessionAuthenticated = true;
        remoteRescueHold = false; AUTOBOT_REMOTE_CATALOG.clear(); SQUAD_VIEW.clear();
        tacticalHostState = "OFFLINE"; tacticalHostPing = -1L; tacticalLastStatusAt = 0L;
        sendSavedStasis(clientConnection);
        clientConnection.writeLine("SHARE|" + (squadTelemetrySharingEnabled ? "1" : "0"));
        requestActiveHostData(clientConnection);
        feedback("Активный Host: " + session.displayName, "green");
        refreshConnectedHostsScreen();
    }

    private static void refreshConnectedHostsScreen() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null) mc.execute(() -> {
            if (mc.currentScreen instanceof ConnectedHostsScreen screen) screen.refreshRows();
            if (mc.currentScreen instanceof DiscoverScreen screen) screen.refreshRows();
        });
    }
    private static void stopHost() {
        if (autobotRecording) cancelAutoBotRecording("Host остановлен");
        if (autobotPlaybackActive || autobotReturning) {
            releaseHubReplayKeys(MinecraftClient.getInstance());
            autobotPlaybackActive = false; autobotReturning = false; autobotActiveSkillId = null;
            autobotPlaybackActions = List.of(); autobotPlaybackIndex = 0; autobotPlaybackTicksLeft = 0;
            autobotPlaybackPauseTicks = 0; autobotReturnStartedAt = 0L; forcedAnchorReturnPending = false;
            feedback("AutoBot остановлен вместе с Host. Синтетические клавиши освобождены.", "yellow");
        }
        HOST_RUNNING.set(false);
        doctorPreparation = null;
        if (healingTask != null) finishPostRescueHealing(MinecraftClient.getInstance(), "Лечение отменено: Host остановлен.");
        lastDoctorResult = null;
        doctorLastRescuedOwner = null;
        doctorLastRescuedPos = null;
        doctorDuplicateBlockUntil = 0L;
        doctorAutoRescueSuppressed = false;
        forcedAnchorReturnPending = false;
        homeRecoveryActive = false;
        homeRecoveryWalkPending = false;
        homeRecoveryCommandIssued = false;
        MinecraftClient.getInstance().execute(() -> releaseReturnKeys(MinecraftClient.getInstance()));
        ServerSocket server = hostServer; if (server != null) try { server.close(); } catch (IOException ignored) { }
        DatagramSocket ds = discoverySocket; if (ds != null) ds.close();
        RelayHostTransport relay = relayHostTransport; relayHostTransport = null; hostRelayRoom = null; if (relay != null) relay.close();
    }

    private static long tacticalHudOfflineTimeoutMillis() { return Math.max(6500L, tacticalHostRefreshMillis * 3L + 1000L); }
    private static void publishDoctorHealth(MinecraftClient mc) {
        ClientPlayerEntity player = mc == null ? null : mc.player;
        if (player == null || !clientSessionAuthenticated || clientConnection == null) return;
        sendClient(String.format(Locale.ROOT, "DOCTOR_HEALTH|%.1f|%.1f",
                player.getHealth(), player.getMaxHealth()));    }

    private static void publishSquadTelemetry(MinecraftClient mc) {
        ClientPlayerEntity player = mc == null ? null : mc.player;
        if (player == null || !clientSessionAuthenticated || clientConnection == null || !squadTelemetrySharingEnabled) return;
        lastTelemetryPublishAt = System.currentTimeMillis();
        int totems = 0;
        for (int i = 0; i < player.getInventory().size(); i++) {
            ItemStack stack = player.getInventory().getStack(i);
            if (stack.isOf(Items.TOTEM_OF_UNDYING)) totems += stack.getCount();
        }
        sendClient(String.format(Locale.ROOT, "TELEMETRY|%.1f|%.1f|%d|%s", player.getHealth(), player.getMaxHealth(), totems, localArmorStatus(player)));
    }

    private static void tickAntiAfkReminder(MinecraftClient mc, ClientPlayerEntity player) {
        if (!antiAfkReminderEnabled) { afkActivityBaselineReady = false; lastAfkReminderAt = 0L; return; }
        long now = System.currentTimeMillis();
        Vec3d pos = player.getEntityPos();
        // An open GUI (inventory, chat, menus, containers) is an intentional
        // interaction context. Suspend AFK reminders until it closes rather
        // than warning while the player is reading or using a screen.
        if (mc.currentScreen != null || player.isSleeping()) {
            lastAfkX = pos.x; lastAfkY = pos.y; lastAfkZ = pos.z;
            lastAfkYaw = player.getYaw(); lastAfkPitch = player.getPitch();
            lastAfkActivityAt = now; lastAfkReminderAt = 0L;
            afkActivityBaselineReady = true;
            return;
        }
        if (!afkActivityBaselineReady) {
            lastAfkX = pos.x; lastAfkY = pos.y; lastAfkZ = pos.z; lastAfkYaw = player.getYaw(); lastAfkPitch = player.getPitch();
            lastAfkActivityAt = now; afkActivityBaselineReady = true; return;
        }
        boolean moved = new Vec3d(lastAfkX, lastAfkY, lastAfkZ).squaredDistanceTo(pos) > 0.0025
                || Math.abs(player.getYaw() - lastAfkYaw) > 2.0f || Math.abs(player.getPitch() - lastAfkPitch) > 2.0f;
        boolean input = mc.options.forwardKey.isPressed() || mc.options.backKey.isPressed()
                || mc.options.leftKey.isPressed() || mc.options.rightKey.isPressed()
                || mc.options.jumpKey.isPressed() || mc.options.sneakKey.isPressed()
                || mc.options.attackKey.isPressed() || mc.options.useKey.isPressed();
        if (moved || input) {
            lastAfkX = pos.x; lastAfkY = pos.y; lastAfkZ = pos.z; lastAfkYaw = player.getYaw(); lastAfkPitch = player.getPitch();
            lastAfkActivityAt = now; lastAfkReminderAt = 0L; return;
        }
        if (now - lastAfkActivityAt >= antiAfkReminderIntervalMillis
                && (lastAfkReminderAt == 0L || now - lastAfkReminderAt >= antiAfkReminderIntervalMillis)) {
            lastAfkReminderAt = now;
            feedback("Anti-AFK: Farex не фиксировал активности " + (antiAfkReminderIntervalMillis / 60000L)
                    + " минут. Это только напоминание — автоматические действия для обхода AFK/анти-чита не выполняются.", "yellow");
        }
    }

        private static void tickMinecraftReconnect(MinecraftClient mc) {
        if (mc == null) return;
        if (mc.player != null && mc.world != null && !mc.isInSingleplayer()) {
            ServerInfo current = mc.getCurrentServerEntry();
            if (current != null && current.address != null && !current.address.isBlank()
                    && ServerAddress.isValid(current.address)) {
                String address = current.address.trim().toLowerCase(Locale.ROOT);
                if (!address.equalsIgnoreCase(lastMinecraftServerAddress)
                        || !Objects.equals(current.name, lastMinecraftServerName)) {
                    lastMinecraftServerAddress = address;
                    lastMinecraftServerName = current.name == null || current.name.isBlank() ? address : current.name;
                    savePersistentSettings();
                }
                if (!autobotRecording && !autobotPlaybackActive && !autobotReturning) { tickHubRecorder(mc, current); tickHubRecovery(mc, current); }
                boolean atHostAnchor = !HOST_RUNNING.get() || hostAnchor == null || hostAnchorDimension == null
                        || hostAnchorDimension.equals(mc.world.getRegistryKey())
                        && mc.player.getEntityPos().squaredDistanceTo(hostAnchor) <= 1.0;
                boolean stableTrustedPosition = (mc.player.isOnGround() || mc.player.isTouchingWater())
                        && !mc.player.hasVehicle() && canStandAt(mc.world, mc.player.getBlockPos())
                        && atHostAnchor && !returningToAnchor && rescueNavigation == null
                        && healingTask == null && !hubReplayActive && !hubRecoveryTriggered && !hubRecording
                        && !autobotRecording && !autobotPlaybackActive && !autobotReturning;
                if (!trustedRejoinCheckPending && !homeRecoveryActive && mc.player.isAlive() && stableTrustedPosition) {
                    BlockPos trustedBlock = mc.player.getBlockPos();
                    boolean changed = lastTrustedServerAddress == null || !lastTrustedServerAddress.equalsIgnoreCase(address)
                            || !Objects.equals(lastTrustedDimension, mc.world.getRegistryKey().getValue().toString())
                            || trustedBlock.getX() != lastTrustedX || trustedBlock.getY() != lastTrustedY
                            || trustedBlock.getZ() != lastTrustedZ;
                    if (changed) {
                        lastTrustedServerAddress = address;
                        lastTrustedDimension = mc.world.getRegistryKey().getValue().toString();
                        lastTrustedX = trustedBlock.getX(); lastTrustedY = trustedBlock.getY(); lastTrustedZ = trustedBlock.getZ();
                        long now = System.currentTimeMillis();
                        if (now - lastTrustedSaveAt >= 3000L) { lastTrustedSaveAt = now; savePersistentSettings(); }
                    }
                }
            }
            return;
        }
        if (!autoReconnectMinecraftEnabled || lastMinecraftServerAddress == null || lastMinecraftServerAddress.isBlank()
                || Set.of("CAPTCHA", "QUEUE", "MAINTENANCE", "JAIL").contains(minecraftReconnectState)
                || !(mc.currentScreen instanceof DisconnectedScreen)) return;
        hubReplayFailed = false;
        long now = System.currentTimeMillis();
        if (lastMinecraftReconnectAttemptAt != 0L && now - lastMinecraftReconnectAttemptAt < 10_000L) return;
        if (!ServerAddress.isValid(lastMinecraftServerAddress)) {
            feedback("Minecraft Reconnect: сохранённый адрес сервера некорректен; автоматический вход остановлен.", "red");
            autoReconnectMinecraftEnabled = false; savePersistentSettings(); return;
        }
        lastMinecraftReconnectAttemptAt = now;
        String address = lastMinecraftServerAddress;
        String name = lastMinecraftServerName == null || lastMinecraftServerName.isBlank() ? address : lastMinecraftServerName;
        feedback("Minecraft Reconnect: повторное подключение к " + name + " через сохранённый адрес...", "yellow");
        ServerInfo info = new ServerInfo(name, address, ServerInfo.ServerType.OTHER);
        ConnectScreen.connect(mc.currentScreen, mc, ServerAddress.parse(address), info, false, null);
    }

    private static void tick(MinecraftClient mc) {
        tickRelayGlobalEvents(mc);
        tickMinecraftReconnect(mc);
        maybeRestoreSession(mc);
        tickAdvertisement(mc);
        if (clientSessionAuthenticated && tacticalHudLastOfflineCheckAt + 500L <= System.currentTimeMillis()) {
            tacticalHudLastOfflineCheckAt = System.currentTimeMillis();
            if (tacticalLastStatusAt > 0L && System.currentTimeMillis() - tacticalLastStatusAt > tacticalHudOfflineTimeoutMillis() && !"OFFLINE".equals(tacticalHostState)) {
                tacticalHostState = "OFFLINE"; tacticalHostPing = -1L;
                if (tacticalHudSoundsEnabled && mc.player != null) mc.player.playSound(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), 0.45f, 0.55f);
                lastTacticalStateSound = "OFFLINE";
                feedback("Host отключился или перестал отвечать.", "red");
            }
        }
        if (HOST_RUNNING.get() && (mc.player == null || mc.world == null)) {
            if (hostWorldMissingSince == 0L) hostWorldMissingSince = System.currentTimeMillis();
            else if (!hostWorldMissingNoticeSent && System.currentTimeMillis() - hostWorldMissingSince > 30000L) {
                // Keep the Host transport/session alive while Minecraft Reconnect retries
                // every ten seconds. Recovery stops only on explicit user action.
                hostWorldMissingNoticeSent = true;
                feedback("Мир недоступен более 30 секунд. Host и Relay-сессия остаются активными; ожидаю автоматического переподключения.", "yellow");
            }
        } else {
            hostWorldMissingSince = 0L;
            hostWorldMissingNoticeSent = false;
        }
        while (!autobotRecording && !autobotPlaybackActive && !autobotReturning && pullKey.wasPressed()) {
            if (localStasis == null) {
                feedback("У вас не задана точка спасения! Наведитесь на люк, кнопку или рычаг и выполните /afp stasisat.", "red");
            } else if (HOST_RUNNING.get()) {
                RESCUE_QUEUE.add(new RescueRequest("HOST", localStasis, "Ручной запрос"));
            } else {
                sendEscapeRequest("Ручной запрос");
            }
        }
        if (!HOST_RUNNING.get() && clientSessionAuthenticated && clientConnection != null && mc.getWindow() != null) {
            long windowHandle = mc.getWindow().getHandle();
            Set<Integer> pressedKeys = readAutoBotPressedKeys(windowHandle);
            if (!pressedKeys.isEmpty()) {
                autobotChordCaptured.addAll(pressedKeys);
            } else if (!autobotChordCaptured.isEmpty()) {
                Set<Integer> completedChord = Set.copyOf(autobotChordCaptured);
                autobotChordCaptured.clear();
                if (mc.currentScreen == null || mc.currentScreen instanceof ChatScreen) {
                    for (String id : AUTOBOT_SUBSCRIPTIONS) {
                        Set<Integer> binding = AUTOBOT_BIND_KEY_SEQUENCES.get(id);
                        if (binding != null && binding.equals(completedChord)) {
                            sendClient("AUTOBOT_RUN|" + id);
                            break;
                        }
                    }
                }
            }
        } else {
            autobotChordCaptured.clear();
        }
        if (HOST_RUNNING.get() && System.currentTimeMillis() - lastTacticalHeartbeatAt >= tacticalHudRefreshMillis) {
            lastTacticalHeartbeatAt = System.currentTimeMillis();
            long stamp = System.currentTimeMillis();
            for (ClientPeer peer : PEERS.values()) peer.connection.writeLine("PING|" + stamp + "|" + tacticalHudRefreshMillis);
        }
        if (!autobotRecording && !autobotPlaybackActive && !autobotReturning && restoreView != null && mc.player != null) {
            mc.player.setYaw(restoreView.yaw); mc.player.setPitch(restoreView.pitch); restoreView = null;
        }
        if (autobotRecording) {
            ServerInfo recordingServer = mc == null ? null : mc.getCurrentServerEntry();
            if (mc == null || mc.player == null || mc.world == null || recordingServer == null || recordingServer.address == null
                    || !recordingServer.address.equalsIgnoreCase(autobotRecordingServer)) cancelAutoBotRecording("мир или сервер стал недоступен");
            else recordAutoBotFrame(mc);
            return;
        }
        if (autobotPlaybackActive) { tickAutoBotPlayback(mc); return; }
        if (autobotReturning) { tickAutoBotReturn(mc); return; }
        if (spyMode && HOST_RUNNING.get() && !rescueInteractionActive) {
            mc.options.sneakKey.setPressed(true);
            spySneakForced = true;
        } else if (spySneakForced && !rescueInteractionActive) {
            mc.options.sneakKey.setPressed(false);
            spySneakForced = false;
        }
        if (healingTask != null) {
            boolean doctorFinished = tickPostRescueHealing(mc);
            if (doctorFinished && rescueNavigation != null && rescueNavigation.waitingForHealing) {
                RescueNavigation nav = rescueNavigation;
                nav.waitingForHealing = false;
                beginRescueReturn(mc, nav);
            }
        } else if (rescueNavigation != null && rescueNavigation.waitingForHealing) {
            RescueNavigation nav = rescueNavigation;
            nav.waitingForHealing = false;
            beginRescueReturn(mc, nav);
        }
        if ((locationWatchdogEnabled || forcedAnchorReturnPending) && healingTask == null
                && !hubReplayActive && !hubRecoveryTriggered && !hubRecording)
            tickReturnToAnchor(mc);
        else if (returningToAnchor && healingTask == null && !hubReplayActive && !hubRecoveryTriggered && !hubRecording)
            abortReturn(mc);
        tickRescueNavigation(mc);
        tickPendingHealingModeRestore(mc);
        tickDoctorPreparation(mc);
        if (healingTask == null && !hubReplayActive && !hubRecording && !hubRecoveryTriggered) {
            tickHomeRecovery(mc);
            trackHomeRecoveryTrigger(mc);
        }
        ClientPlayerEntity player = mc.player;
        if (HOST_RUNNING.get() && player != null && player.isAlive()) {
            tickAntiAfkReminder(mc, player);
            float health = player.getHealth();
            if (lastHostHealth >= 0.0f && panicLockdownEnabled && panicDamageAlertsEnabled
                    && health < lastHostHealth - 0.1f && System.currentTimeMillis() - lastPanicAlertAt > 3000L) {
                lastPanicAlertAt = System.currentTimeMillis();
                var recentDamage = player.getRecentDamageSource();
                var attacker = recentDamage == null ? null : recentDamage.getAttacker();
                String source = attacker instanceof PlayerEntity attackerPlayer
                        ? "Источник по данным Minecraft: игрок " + attackerPlayer.getName().getString() + "."
                        : "Источник не определён: возможен урон от окружения или неатрибутированный игрок.";
                broadcastHostAlert("ТРЕВОГА: Host потерял здоровье (" + String.format(Locale.ROOT, "%.1f", lastHostHealth)
                        + " → " + String.format(Locale.ROOT, "%.1f", health)
                        + " HP). " + source + " Проверьте базу.");
            }
            lastHostHealth = health;
        } else if (!HOST_RUNNING.get()) lastHostHealth = -1.0f;
        if (player != null && mc.world != null) {
            if (HOST_RUNNING.get() && player.isCreative()
                    && !(healingTask != null && (healingTask.creativeRefillPending
                    || healingTask.creativePhase != 0 || healingTask.postHealingRefillInProgress
                    || healingTask.modeSwitchTarget != null))) {
                String currentCreativeServerHash = pearlServerFingerprint(mc);
                if (!creativeModePreviouslyObserved || !Objects.equals(creativeModeKnownServerHash, currentCreativeServerHash)) {
                    creativeModePreviouslyObserved = true;
                    creativeModeKnownServerHash = currentCreativeServerHash;
                    savePersistentSettings();
                }
            }
            if (!HOST_RUNNING.get() && clientSessionAuthenticated && clientConnection != null && squadTelemetrySharingEnabled && System.currentTimeMillis() - lastTelemetryPublishAt >= 1000L)
                publishSquadTelemetry(mc);
            long pearlNow = System.currentTimeMillis();
            if (pearlNow - lastPearlScanAt >= 250L) {
                lastPearlScanAt = pearlNow;
                String previousPearlStatus = localPearlStatus;
                localPearlStatus = scanLocalPearlStatus(mc, player);
                if ("READY".equals(localPearlStatus)) {
                    pearlAbsenceReminderSent = false;
                    lastPearlReminderAt = 0L;
                } else if ("EMPTY".equals(localPearlStatus) && stasisWarningEnabled
                        && (!pearlAbsenceReminderSent || lastPearlReminderAt == 0L
                        || pearlNow - lastPearlReminderAt >= stasisWarningRepeatMillis)) {
                    pearlAbsenceReminderSent = true;
                    lastPearlReminderAt = pearlNow;
                    boolean hasVerifiedLastPosition = lastPearlStasisPosition != null
                            && Objects.equals(lastPearlStasisServerHash, pearlServerFingerprint(mc))
                            && Objects.equals(lastPearlStasisDimension, mc.world.getRegistryKey().getValue().toString());
                    Vec3d reminderPosition = hasVerifiedLastPosition
                            ? lastPearlStasisPosition : new Vec3d(localStasis.getX() + 0.5,
                                    localStasis.getY() + 0.5, localStasis.getZ() + 0.5);
                    String coords = String.format(Locale.ROOT, "%.2f, %.2f, %.2f",
                            reminderPosition.x, reminderPosition.y, reminderPosition.z);
                    feedback((hasVerifiedLastPosition
                            ? "Жемчуг отсутствует в стазис-камере. Последнее известное положение: "
                            : "Стазис-камера пуста. Брось эндер-жемчуг обратно в камеру. Координаты камеры: ")
                            + coords + ". Проверь камеру и верни жемчуг в неё.", "red");
                }
            }
            if (!HOST_RUNNING.get() && clientSessionAuthenticated && clientConnection != null && squadTelemetrySharingEnabled
                    && pearlNow - lastPearlPublishAt >= 1000L) {
                lastPearlPublishAt = pearlNow;
                publishLocalPearlStatus(mc, player);
            }
            if (stasisWarningEnabled && localStasis != null && "EMPTY".equals(localPearlStatus)) {
                if (lastStasisWarningShownAt == 0L || pearlNow - lastStasisWarningShownAt >= stasisWarningRepeatMillis) {
                    lastStasisWarningShownAt = pearlNow;
                    stasisWarningVisibleUntil = Long.MAX_VALUE;
                    playAfpSound("STASIS");
                }
            } else if ("READY".equals(localPearlStatus)) {
                stasisWarningVisibleUntil = 0L;
            }
            discoveryPosition = player.getEntityPos();
            String serverKey = mc.getCurrentServerEntry() == null ? "singleplayer"
                    : mc.getCurrentServerEntry().address.trim().toLowerCase(Locale.ROOT);
            String fingerprintSource = serverKey + "|" + mc.world.getRegistryKey().getValue();
            if (!fingerprintSource.equals(discoveryFingerprintSource)) {
                discoveryFingerprintSource = fingerprintSource;
                discoveryWorldFingerprint = worldFingerprint(mc);
            }
        }
        if (HOST_RUNNING.get() && healingTask == null && player != null && player.isAlive()
                && !player.isSpectator()
                && isSmartInventoryAllowedAtTrustedLocation(mc, player)) tickSmartInventory(mc, player);
        if (player == null || !player.isAlive() || player.isCreative() || player.isSpectator()) {
            Arrays.fill(previousArmorPresent, false);
            Arrays.fill(previousArmorStacks, ItemStack.EMPTY);
        }
        else checkArmorBreakRescue(player);
        if (autoEnabled && !remoteRescueHold && player != null && player.isAlive()
                && !player.isCreative() && !player.isSpectator()) {
            boolean handTotem = player.getMainHandStack().isOf(Items.TOTEM_OF_UNDYING) || player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING);
            int total = 0; for (int i = 0; i < player.getInventory().size(); i++) { ItemStack s = player.getInventory().getStack(i); if (s.isOf(Items.TOTEM_OF_UNDYING)) total += s.getCount(); }
            // A Totem in either hand suppresses automatic rescue. Otherwise use the configurable thresholds.
            boolean hasInventoryTotem = total > 0;
            boolean danger = !handTotem && (hasInventoryTotem
                    ? player.getHealth() <= autoRescueWithTotemHp
                    : player.getHealth() <= autoRescueNoTotemHp);
            float doctorRecoveryThreshold = Math.min(player.getMaxHealth(),
                    (hasInventoryTotem ? autoRescueWithTotemHp : autoRescueNoTotemHp) + 2.0f);
            if (doctorAutoRescueSuppressed && player.getHealth() >= doctorRecoveryThreshold)
                doctorAutoRescueSuppressed = false;
            long now = System.nanoTime();
            if (danger && !doctorAutoRescueSuppressed && healingTask == null && rescueNavigation == null
                    && !forcedAnchorReturnPending && now - lastAutoPull > AUTO_COOLDOWN_NANOS) {
                lastAutoPull = now;
                if (localStasis == null) {
                    if (now - lastMissingStasisNotice > 30_000_000_000L) {
                        lastMissingStasisNotice = now;
                        feedback("Автоспасение: точка не задана. Укажи люк, кнопку или рычаг через /afp stasisat.", "red");
                    }
                }
                else if (HOST_RUNNING.get()) {
                    boolean alreadyQueued = RESCUE_QUEUE.stream().anyMatch(request ->
                            "HOST".equalsIgnoreCase(request.owner) && Objects.equals(request.pos, localStasis));
                    boolean sameOwnerRecentlyRescued = "HOST".equalsIgnoreCase(doctorLastRescuedOwner)
                            && System.currentTimeMillis() < doctorDuplicateBlockUntil;
                    if (!alreadyQueued && !sameOwnerRecentlyRescued)
                        RESCUE_QUEUE.add(new RescueRequest("HOST", localStasis, "Автоспасение по HP"));
                }
                else sendEscapeRequest("Автоспасение по здоровью");
            }
        }
        if (HOST_RUNNING.get() && rescueNavigation == null && healingTask == null && doctorPreparation == null
                && !hubReplayActive && !hubRecoveryTriggered && !forcedAnchorReturnPending
                && !returningToAnchor && pendingHealingRestoreMode == null && !RESCUE_QUEUE.isEmpty()) {
            RescueRequest request = RESCUE_QUEUE.poll();
            if (request != null) {
                boolean duplicateDoctorPull = System.currentTimeMillis() < doctorDuplicateBlockUntil
                        && doctorLastRescuedOwner != null && request.owner != null
                        && request.owner.equalsIgnoreCase(doctorLastRescuedOwner);
                if (duplicateDoctorPull) {
                    // Drain already queued repeats for this rescued player in one pass;
                    // otherwise each tick prints another identical "already handled" notice.
                    RESCUE_QUEUE.removeIf(queued -> queued.owner != null && request.owner != null
                            && queued.owner.equalsIgnoreCase(request.owner));
                    setRemoteRescueHold(request.owner, false);
                    feedback("Повторные Pull пропущены: Doctor уже обрабатывает или недавно обработал этого игрока.", "yellow");
                } else {
                    aimAndInteract(mc, request);
                    // If validation/path planning rejected the request before a navigation
                    // task was created, do not leave the requesting Client's auto-rescue held.
                    if (rescueNavigation == null) setRemoteRescueHold(request.owner, false);
                }
            }
        }
    }


    /** Detects death or a large server-side teleport and remembers the exact pre-event position. */
    private static void trackHomeRecoveryTrigger(MinecraftClient mc) {
        if (healingTask != null || hubReplayActive || hubRecording || hubRecoveryTriggered || forcedAnchorReturnPending) return;
        ClientPlayerEntity player = mc.player;
        if (!HOST_RUNNING.get()) {
            lastObservedPosition = null;
            lastObservedDimension = null;
            lastObservedAlive = false;
            homeRecoveryDeathPending = false;
            homeRecoveryActive = false;
            homeRecoveryWalkPending = false;
            homeRecoveryCommandIssued = false;
            return;
        }
        if (player == null || mc.world == null) {
            // Only a real death screen should schedule death recovery. Disconnects and
            // server transfers are handled by Minecraft Reconnect and must retain the
            // small-drift walking path instead of forcing an unnecessary /home.
            if (lastObservedAlive && lastObservedPosition != null && lastObservedDimension != null
                    && mc.currentScreen instanceof DeathScreen) {
                homeRecoveryDeathPending = true;
            } else if (mc.currentScreen instanceof DisconnectedScreen && homeRecoveryActive) {
                // A network loss interrupts the current /home attempt but is not a failed
                // recovery cycle. Let Minecraft Reconnect restore the session first.
                homeRecoveryActive = false;
                homeRecoveryCommandIssued = false;
                homeRecoveryCooldownPending = false;
                homeRecoverySuggestionsPending = false;
                homeRecoveryCompletionId = -1;
                homeRecoveryNextActionAt = 0L;
                locationWatchdogNextRecoveryAt = System.currentTimeMillis() + 10_000L;
            }
            lastObservedAlive = false;
            return;
        }
        if (homeRecoveryDeathPending && player.isAlive()) {
            homeRecoveryDeathPending = false;
            // A death/respawn changes the player's current position, not the Host's
            // trusted base anchor. Recover to the last verified anchor, not the
            // position from the tick immediately before death.
            Vec3d target = hostAnchor != null && hostAnchorDimension != null ? hostAnchor : lastObservedPosition;
            RegistryKey<World> targetDimension = hostAnchor != null && hostAnchorDimension != null
                    ? hostAnchorDimension : lastObservedDimension;
            startHomeRecovery(mc, target, targetDimension);
        }
        Vec3d current = player.getEntityPos();
        RegistryKey<World> dimension = mc.world.getRegistryKey();
        if (!homeRecoveryActive && lastObservedPosition != null && lastObservedDimension != null) {
            boolean died = lastObservedAlive && !player.isAlive();
            boolean changedDimension = lastObservedAlive && player.isAlive() && !dimension.equals(lastObservedDimension);
            boolean farTeleport = lastObservedAlive && player.isAlive()
                    && dimension.equals(lastObservedDimension)
                    && current.squaredDistanceTo(lastObservedPosition) >= 256.0;
            if (died || changedDimension || farTeleport) {
                // A death/teleport invalidates the old path and its movement-key state.
                // Never let a pre-teleport trapdoor route keep steering Farex after respawn.
                if (rescueNavigation != null) {
                    abortRescueNavigation(mc, "Смерть или телепортация обнаружена: сбрасываю старую навигацию к точке спасения.");
                } else {
                    releaseReturnKeys(mc);
                    rescueBreakingBlock = null;
                }
                // Unexpected displacement must recover to the persistent trusted anchor.
                // lastObservedPosition is only a per-tick teleport detector and is not the base.
                Vec3d target = hostAnchor != null && hostAnchorDimension != null ? hostAnchor : lastObservedPosition;
                RegistryKey<World> targetDimension = hostAnchor != null && hostAnchorDimension != null
                        ? hostAnchorDimension : lastObservedDimension;
                startHomeRecovery(mc, target, targetDimension);
            }
        }
        if (player.isAlive() && !homeRecoveryActive) {
            lastObservedPosition = current;
            lastObservedDimension = dimension;
        }
        lastObservedAlive = player.isAlive();
    }

    private static void persistTrustedLocation(MinecraftClient mc) {
        if (mc == null || mc.player == null || mc.world == null || mc.isInSingleplayer()) return;
        ServerInfo server = mc.getCurrentServerEntry();
        if (server == null || server.address == null || !ServerAddress.isValid(server.address)) return;
        BlockPos pos = mc.player.getBlockPos();
        lastTrustedServerAddress = server.address;
        lastTrustedDimension = mc.world.getRegistryKey().getValue().toString();
        lastTrustedX = pos.getX(); lastTrustedY = pos.getY(); lastTrustedZ = pos.getZ();
        lastTrustedSaveAt = System.currentTimeMillis();
        trustedRejoinCheckPending = false;
        savePersistentSettings();
    }

    private static void markHomeRecoveryPositionHandled(MinecraftClient mc) {
        if (mc.player != null && mc.player.isAlive() && mc.world != null) {
            lastObservedPosition = mc.player.getEntityPos();
            lastObservedDimension = mc.world.getRegistryKey();
            lastObservedAlive = true;
        }
    }

    private static boolean isSafeHomeName(String name) {
        return name != null && name.matches("[\\p{L}\\p{N}_.-]{1,32}") && !name.matches("[\\p{N}]+");
    }

    private static boolean hasTrustedRecoveryHome() {
        return isSafeHomeName(preferredRecoveryHome);
    }

    private static void startHomeRecovery(MinecraftClient mc, Vec3d target, RegistryKey<World> dimension) {
        if (homeRecoveryActive) return;
        if (target == null || dimension == null) {
            // Missing anchor data is not evidence of an attack and must not count as a
            // failed recovery cycle. Wait before reporting again; never invent XYZ/home.
            locationWatchdogNextRecoveryAt = System.currentTimeMillis() + 10_000L;
            feedback("Home Recovery остановлен: доверенная исходная точка неизвестна. Не буду угадывать координаты.", "red");
            return;
        }
        if (mc.getNetworkHandler() == null) {

            markHomeRecoveryPositionHandled(mc);
            locationWatchdogNextRecoveryAt = System.currentTimeMillis() + 10_000L;
            feedback("Home Recovery приостановлен: сетевое соединение недоступно. Продолжу после переподключения.", "yellow");
            return;
        }
        if (homeRecoveryWalkPending) {
            homeRecoveryWalkPending = false;
            registerLocationWatchdogFailure("пеший возврат после /home не достиг исходной XYZ");
        }
        homeRecoveryActive = true;
        playAfpSound("RECOVERY");
        homeRecoveryCooldownPending = false;
        homeRecoveryCommandStartedAt = 0L;
        homeRecoveryTarget = target;
        homeRecoveryDimension = dimension;
        homeRecoveryNames = List.of();
        homeRecoveryIndex = 0;
        homeRecoveryCommandIssued = false;
        homeRecoveryCommandStartPosition = null;
        homeRecoveryCommandStartDimension = null;
        homeRecoveryTabFallbackRequested = false;
        homeRecoverySuggestionsPending = false;
        homeRecoveryNextActionAt = System.currentTimeMillis() + 500L;
        feedback("Farex потерял исходную позицию. Получаю список /home через TAB; сначала проверю ранее найденный дом, затем остальные варианты.", "yellow");
        if (mc.player != null && mc.player.isAlive()) requestHomeRecoverySuggestions(mc);
    }

    private static void requestHomeRecoverySuggestions(MinecraftClient mc) {
        long requestNow = System.currentTimeMillis();
        String requestServerHash = pearlServerFingerprint(mc);
        if (Objects.equals(lastHomeSuggestionsRequestServerHash, requestServerHash)
                && requestNow - lastHomeSuggestionsRequestAt < 120_000L) {
            homeRecoveryTabFallbackRequested = true;
            homeRecoverySuggestionsPending = false;
            homeRecoveryCompletionId = -1;
            if (hasTrustedRecoveryHome()) {
                homeRecoveryNames = List.of(preferredRecoveryHome);
                homeRecoveryIndex = 0;
                homeRecoveryCommandIssued = false;
                homeRecoveryNextActionAt = requestNow + 250L;
                feedback("Повторный TAB-запрос /home подавлен: использую ранее подтверждённый дом /home " + preferredRecoveryHome + ".", "yellow");
            } else {
                homeRecoveryActive = false;

                markHomeRecoveryPositionHandled(mc);
                locationWatchdogNextRecoveryAt = requestNow + 120_000L;
                feedback("Повторный TAB-запрос /home подавлен на 2 минуты. Не отправляю неизвестные или числовые имена домов.", "red");
            }
            return;
        }
        lastHomeSuggestionsRequestAt = requestNow;
        lastHomeSuggestionsRequestServerHash = requestServerHash;
        homeRecoveryTabFallbackRequested = true;
        homeRecoverySuggestionsPending = true;
        homeRecoveryGeneration++;
        homeRecoverySuggestionsStartedAt = requestNow;
        var handler = mc.getNetworkHandler();
        if (handler == null) {
            homeRecoverySuggestionsPending = false;
            if (hasTrustedRecoveryHome()) {
                homeRecoveryNames = List.of(preferredRecoveryHome);
                homeRecoveryIndex = 0;
                homeRecoveryCommandIssued = false;
                homeRecoveryNextActionAt = System.currentTimeMillis() + 250L;
                feedback("Серверные TAB-подсказки недоступны. Пробую сохранённый дом /home " + preferredRecoveryHome + ".", "yellow");
            } else {
                homeRecoveryActive = false;

                markHomeRecoveryPositionHandled(mc);
                feedback("Нет соединения для запроса серверных TAB-подсказок /home.", "red");
            }
            return;
        }

        // Ask the actual server for completions. The local Brigadier dispatcher does not
        // contain server-side homes (for example, MineBlaze /home suggestions).
        int requestId = ++commandCompletionSequence;
        if (requestId == 0) requestId = ++commandCompletionSequence;
        homeRecoveryCompletionId = requestId;
        try {
            handler.sendPacket(new RequestCommandCompletionsC2SPacket(requestId, "/home "));
            feedback("Запрашиваю список домов у сервера через TAB…", "yellow");
        } catch (Exception e) {
            homeRecoverySuggestionsPending = false;
            homeRecoveryCompletionId = -1;
            if (hasTrustedRecoveryHome()) {
                homeRecoveryNames = List.of(preferredRecoveryHome);
                homeRecoveryIndex = 0;
                homeRecoveryCommandIssued = false;
                homeRecoveryNextActionAt = System.currentTimeMillis() + 250L;
                feedback("Не удалось запросить TAB у сервера. Пробую сохранённый дом /home " + preferredRecoveryHome + ".", "yellow");
            } else {
                homeRecoveryActive = false;

                markHomeRecoveryPositionHandled(mc);
                feedback("Ошибка запроса серверных TAB-подсказок: " + e.getMessage(), "red");
            }
        }
    }

    /**
     * Called by the packet mixin when the server answers our command-completion request.
     * The request id prevents normal chat-screen TAB responses from being mistaken for ours.
     */
    public static void onServerHomeRecoverySuggestions(int completionId, Suggestions suggestions) {
        if (completionId != homeRecoveryCompletionId || !homeRecoverySuggestionsPending) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.execute(() -> {
            if (completionId != homeRecoveryCompletionId || !homeRecoverySuggestionsPending || !homeRecoveryActive) return;
            homeRecoverySuggestionsPending = false;
            homeRecoveryCompletionId = -1;
            if (suggestions == null) {
                handleHomeRecoverySuggestionFailure(mc, "Сервер вернул пустой ответ TAB.");
                return;
            }
            LinkedHashSet<String> names = new LinkedHashSet<>();
            if (hasTrustedRecoveryHome()) names.add(preferredRecoveryHome);
            for (var suggestion : suggestions.getList()) {
                String name = suggestion.getText().trim();
                name = name.replaceFirst("(?i)^/?home\\s+", "").trim();
                if (name.contains(" ")) name = name.substring(0, name.indexOf(' ')).trim();
                if (isSafeHomeName(name) && !name.startsWith("<") && !name.contains("\n")) names.add(name);
            }
            homeRecoveryNames = List.copyOf(names);
            homeRecoveryIndex = 0;
            homeRecoveryCommandIssued = false;
            homeRecoveryNextActionAt = System.currentTimeMillis() + 750L;
            if (homeRecoveryNames.isEmpty()) {
                handleHomeRecoverySuggestionFailure(mc, "Сервер ответил, но не предложил ни одного имени дома.");
            } else {
                feedback("Сервер прислал вариантов /home: " + homeRecoveryNames.size() + ". Проверяю каждый по координатам.", "aqua");
            }
        });
    }

    private static void handleHomeRecoverySuggestionFailure(MinecraftClient mc, String reason) {
        if (hasTrustedRecoveryHome()) {
            homeRecoveryNames = List.of(preferredRecoveryHome);
            homeRecoveryIndex = 0;
            homeRecoveryCommandIssued = false;
            homeRecoveryNextActionAt = System.currentTimeMillis() + 500L;
            feedback(reason + " Пробую сохранённый дом /home " + preferredRecoveryHome + ".", "yellow");
        } else {
            homeRecoveryActive = false;

            markHomeRecoveryPositionHandled(mc);
            registerLocationWatchdogFailure(reason + "; сохранённого дома нет");
            feedback(reason + " Сохранённого дома нет — название угадывать не буду.", "red");
        }
    }

    private static void tickHomeRecovery(MinecraftClient mc) {
        if (healingTask != null || hubReplayActive || hubRecording || hubRecoveryTriggered) return;
        if (!HOST_RUNNING.get()) { homeRecoveryActive = false; homeRecoveryCommandIssued = false; return; }
        if (!homeRecoveryActive || mc.player == null || !mc.player.isAlive() || mc.getNetworkHandler() == null) return;
        if (!homeRecoveryTabFallbackRequested) {
            requestHomeRecoverySuggestions(mc);
            return;
        }
        long now = System.currentTimeMillis();
        if (homeRecoverySuggestionsPending) {
            if (now - homeRecoverySuggestionsStartedAt < 5000L) return;
            homeRecoverySuggestionsPending = false;
            homeRecoveryCompletionId = -1;
            homeRecoveryGeneration++;
            if (hasTrustedRecoveryHome()) {
                homeRecoveryNames = List.of(preferredRecoveryHome);
                homeRecoveryIndex = 0;
                homeRecoveryCommandIssued = false;
                homeRecoveryNextActionAt = now;
                feedback("TAB не ответил за 5 секунд. Пробую ранее сохранённый дом /home " + preferredRecoveryHome + ".", "yellow");
            } else {
                homeRecoveryActive = false;

                markHomeRecoveryPositionHandled(mc);
                registerLocationWatchdogFailure("TAB не ответил, сохранённого дома нет");
                feedback("TAB не ответил за 5 секунд, а сохранённого дома нет. Не могу безопасно угадать название /home.", "red");
                return;
            }
        }
        // While a /home command is in flight, keep checking every client tick.
        // homeRecoveryNextActionAt is its timeout, not a delay before checking success.
        if (!homeRecoveryCommandIssued && now < homeRecoveryNextActionAt) return;
        if (homeRecoveryIndex >= homeRecoveryNames.size()) {
            homeRecoveryActive = false;
            homeRecoveryCommandIssued = false;

            markHomeRecoveryPositionHandled(mc);
            registerLocationWatchdogFailure("Ни один дом не совпал с исходной позицией");
            feedback("Ни один дом не совпал с исходной позицией. Перебор завершён без выбора неверного дома.", "red");
            return;
        }
        if (!homeRecoveryCommandIssued && mc.world != null
                && homeRecoveryDimension.equals(mc.world.getRegistryKey())
                && mc.player.getEntityPos().squaredDistanceTo(homeRecoveryTarget) <= 1.0
                && canStandAt(mc.world, mc.player.getBlockPos())) {
            // The player may already have reached the trusted location while the
            // recovery request was being initialized. Update the teleport detector's
            // baseline before returning; otherwise trackHomeRecoveryTrigger() sees the
            // old pre-recovery position later in this same tick and starts Home again.
            Vec3d confirmedPosition = mc.player.getEntityPos();
            hostAnchor = confirmedPosition;
            hostAnchorDimension = mc.world.getRegistryKey();
            homeRecoveryActive = false;
            homeRecoveryCommandIssued = false;
            homeRecoveryCooldownPending = false;
            homeRecoverySuggestionsPending = false;
            homeRecoveryCompletionId = -1;
            homeRecoveryTabFallbackRequested = false;
            homeRecoveryCommandStartPosition = null;
            homeRecoveryCommandStartDimension = null;
            homeRecoveryNames = List.of();
            homeRecoveryIndex = 0;
            homeRecoveryWalkPending = false;
            locationWatchdogFailures = 0;
            locationWatchdogNextRecoveryAt = 0L;
            lastObservedPosition = confirmedPosition;
            lastObservedDimension = mc.world.getRegistryKey();
            lastObservedAlive = true;
            trustedRejoinCheckPending = false;
            persistTrustedLocation(mc);
            setMinecraftReconnectState("CONNECTED", "Home Recovery подтвердил исходную локацию после переподключения.");
            feedback("Farex уже находится на исходных координатах — телепортация не требуется.", "green");
            return;
        }
        if (homeRecoveryCooldownPending) {
            CooldownQuorum cooldownQuorum = activeCooldownQuorum;
            if (cooldownQuorum != null && cooldownQuorum.serverHash.equals(pearlServerFingerprint(mc))
                    && now - cooldownQuorum.startedAt < 2500L) return;
            if (now < homeRecoveryNextActionAt) return;
            homeRecoveryCooldownPending = false;
            homeRecoveryCommandIssued = false;
            homeRecoveryCommandStartPosition = null;
            homeRecoveryCommandStartDimension = null;
            homeRecoveryNextActionAt = now;
            feedback("Ограничение /home истекло. Повторяю тот же дом.", "aqua");
        }
        if (!homeRecoveryCommandIssued) {
            long cachedCooldownUntil = HOME_COOLDOWN_UNTIL.getOrDefault(pearlServerFingerprint(mc), 0L);
            if (now < cachedCooldownUntil) {
                homeRecoveryCooldownPending = true;
                homeRecoveryNextActionAt = cachedCooldownUntil;
                return;
            }
            String home = homeRecoveryNames.get(homeRecoveryIndex);
            if (!isSafeHomeName(home)) {
                feedback("Пропускаю недопустимое имя дома. Числовые варианты вроде /home 1 запрещены.", "red");
                homeRecoveryIndex++;
                homeRecoveryNextActionAt = now + 250L;
                return;
            }
            feedback("Пробую /home " + home + " (" + (homeRecoveryIndex + 1) + "/" + homeRecoveryNames.size() + ").", "aqua");
            homeRecoveryCommandStartPosition = mc.player.getEntityPos();
            homeRecoveryCommandStartDimension = mc.world == null ? null : mc.world.getRegistryKey();
            mc.getNetworkHandler().sendChatCommand("home " + home);
            homeRecoveryCommandIssued = true;
            homeRecoveryCommandStartedAt = now;
            homeRecoveryNextActionAt = now + 4500L;
            return;
        }
        Vec3d actual = mc.player.getEntityPos();
        boolean sameDimension = mc.world != null && homeRecoveryDimension.equals(mc.world.getRegistryKey());
        // A successful command is not proof of a successful recovery. The actual
        // destination must match the trusted XYZ and dimension within the bounded
        // tolerance; merely moving one block (or changing dimension) is insufficient.
        boolean exactPosition = actual.squaredDistanceTo(homeRecoveryTarget) <= 1.0
                && canStandAt(mc.world, mc.player.getBlockPos());
        if (sameDimension && exactPosition) {
            homeRecoveryWalkPending = false;

            preferredRecoveryHome = homeRecoveryNames.get(homeRecoveryIndex);
            hostAnchor = actual;
            hostAnchorDimension = mc.world.getRegistryKey();
            locationWatchdogFailures = 0;
            locationWatchdogNextRecoveryAt = 0L;
            savePersistentSettings();
            homeRecoveryActive = false;
            homeRecoveryCommandIssued = false;
            lastObservedPosition = actual;
            lastObservedDimension = mc.world.getRegistryKey();
            persistTrustedLocation(mc);
            trustedRejoinCheckPending = false;
            setMinecraftReconnectState("CONNECTED", "Home Recovery восстановил и подтвердил сохранённую игровую локацию.");
            homeRecoveryCommandStartPosition = null;
            homeRecoveryCommandStartDimension = null;
            feedback("Дом /home " + preferredRecoveryHome
                    + " подтвердил доверенные XYZ и измерение. Сохранил его как первый вариант восстановления.", "green");
            return;
        }
        boolean walkableOffset = sameDimension
                && canStandAt(mc.world, mc.player.getBlockPos())
                && canStandAt(mc.world, BlockPos.ofFloored(homeRecoveryTarget))
                && Math.abs(actual.x - homeRecoveryTarget.x) <= 24.0
                && Math.abs(actual.z - homeRecoveryTarget.z) <= 24.0
                && Math.abs(actual.y - homeRecoveryTarget.y) <= 6.0;
        if (walkableOffset) {

            boolean homeMovedPlayer = homeRecoveryCommandStartPosition != null
                    && actual.squaredDistanceTo(homeRecoveryCommandStartPosition) > 0.25;
            String candidateHome = homeRecoveryNames.get(homeRecoveryIndex);
            if (homeMovedPlayer) {
                preferredRecoveryHome = candidateHome;
                savePersistentSettings();
            }
            hostAnchor = homeRecoveryTarget;
            hostAnchorDimension = homeRecoveryDimension;
            homeRecoveryActive = false;
            homeRecoveryCommandIssued = false;
            homeRecoveryCooldownPending = false;
            homeRecoveryNextActionAt = 0L;
            homeRecoverySuggestionsPending = false;
            homeRecoveryCompletionId = -1;
            homeRecoveryNames = List.of();
            homeRecoveryIndex = 0;
            homeRecoveryCommandStartPosition = null;
            homeRecoveryCommandStartDimension = null;
            trustedRejoinCheckPending = false;
            returningToAnchor = false;
            watchdogNavigation = null;
            watchdogNavigationTarget = null;
            watchdogBlockedDoors.clear();
            watchdogReplans = 0;
            locationWatchdogNextRecoveryAt = 0L;
            homeRecoveryWalkPending = true;
            hubRecoveryTriggered = false;





            markHomeRecoveryPositionHandled(mc);
            feedback(homeMovedPlayer
                    ? "Дом /home " + candidateHome + " вернул Farex рядом с исходной точкой. Возвращаюсь пешком к точным XYZ."
                    : "Farex уже находится в пределах безопасного пешего маршрута к исходной точке. Возвращаюсь к точным XYZ без сохранения неподтверждённого дома.",
                    "yellow");
            return;
        }
        if (now < homeRecoveryNextActionAt) return;
        feedback("/home " + homeRecoveryNames.get(homeRecoveryIndex) + " не совпал с исходными координатами. Проверяю следующий дом.", "yellow");
        homeRecoveryIndex++;
        homeRecoveryCommandIssued = false;
        homeRecoveryNextActionAt = now + 250L;
    }

    private static boolean isSmartInventoryAllowedAtTrustedLocation(MinecraftClient mc, ClientPlayerEntity player) {
        if (mc == null || mc.world == null || player == null || !HOST_RUNNING.get()) return false;
        if (isTrustedReconnectLocation(mc)) {
            trustedRejoinCheckPending = false;
        }
        if (homeRecoveryActive || homeRecoveryWalkPending || trustedRejoinCheckPending
                || rescueNavigation != null || returningToAnchor || healingTask != null
                || hubReplayActive || hubRecoveryTriggered || forcedAnchorReturnPending)
            return false;
        ServerInfo current = mc.getCurrentServerEntry();
        if (lastTrustedServerAddress != null && current != null && current.address != null) {
            if (!current.address.equalsIgnoreCase(lastTrustedServerAddress)) return false;
            if (lastTrustedDimension != null
                    && !lastTrustedDimension.equals(mc.world.getRegistryKey().getValue().toString())) return false;
            Vec3d trusted = new Vec3d(lastTrustedX + 0.5, lastTrustedY, lastTrustedZ + 0.5);
            if (player.getEntityPos().squaredDistanceTo(trusted) > 1.0) return false;
        }
        return true;
    }

    private static void tickSmartInventory(MinecraftClient mc, ClientPlayerEntity player) {
        if (!isSmartInventoryAllowedAtTrustedLocation(mc, player)
                || mc.currentScreen != null || mc.interactionManager == null
                || player.currentScreenHandler != player.playerScreenHandler) return;
        // Inventory clicks can desynchronise movement/interactions with Anchor and Stasis.
        // Never mutate slots while either navigation controller owns the player.
        if (rescueNavigation != null || returningToAnchor) return;
        long now = System.currentTimeMillis();

        // Farex's main hand is reserved as an empty interaction hand.
        if (player.isUsingItem() && (!player.getMainHandStack().isEmpty()
                || player.getActiveHand() == Hand.MAIN_HAND)) player.stopUsingItem();

        if (discardRetreatTicks > 0) {
            player.setYaw(discardRetreatYaw);
            mc.options.forwardKey.setPressed(true);
            mc.options.sprintKey.setPressed(false);
            mc.options.jumpKey.setPressed(false);
            if (--discardRetreatTicks == 0) {
                mc.options.forwardKey.setPressed(false);
                player.setYaw(discardOriginalYaw);
            }
            return;
        }

        // Preserve the main-hand stack first; the main hand must be empty during normal operation.
        if (!player.isUsingItem() && !player.getMainHandStack().isEmpty()) {
            int selected = player.getInventory().getSelectedSlot();
            int destination = -1;
            for (int slot = 0; slot < 36; slot++) {
                if (slot != selected && player.getInventory().getStack(slot).isEmpty()) { destination = slot; break; }
            }
            if (destination < 0) {
                int discardSlot = findLowestValueDiscardSlot(player, selected);
                if (discardSlot < 0) return;
                float yaw = player.getYaw();
                player.setYaw(yaw + 90.0f);
                int syncId = player.playerScreenHandler.syncId;
                mc.interactionManager.clickSlot(syncId, inventoryIndexToHandlerSlot(discardSlot), 1, SlotActionType.THROW, player);
                // The selected stack is transferred into the just-freed slot immediately.
                mc.interactionManager.clickSlot(syncId, inventoryIndexToHandlerSlot(selected), 0, SlotActionType.PICKUP, player);
                mc.interactionManager.clickSlot(syncId, inventoryIndexToHandlerSlot(discardSlot), 0, SlotActionType.PICKUP, player);
                player.setYaw(yaw);
                discardOriginalYaw = yaw;
                discardRetreatYaw = yaw + 90.0f;
                discardRetreatTicks = 12;
                if (rescueNavigation != null) rescueNavigation.path = List.of();
                lastSmartInventoryAction = now;
                feedback("Ведущая рука освобождена: выброшен целый стак с минимальным баллом, предмет сохранён в его слоте.", "yellow");
                return;
            }
            int syncId = player.playerScreenHandler.syncId;
            mc.interactionManager.clickSlot(syncId, inventoryIndexToHandlerSlot(selected), 0, SlotActionType.PICKUP, player);
            mc.interactionManager.clickSlot(syncId, inventoryIndexToHandlerSlot(destination), 0, SlotActionType.PICKUP, player);
            lastSmartInventoryAction = now;
            feedback("Ведущая рука освобождена: предмет сохранён в инвентаре.", "green");
            return;
        }
        // AFP never places food or ordinary items in the offhand. Only a Totem may occupy it.
        if (player.isUsingItem()) return;
        if (now - lastSmartInventoryAction < 750L) return;
        int syncId = player.playerScreenHandler.syncId;
        // Clear an accidental non-Totem offhand stack into an empty inventory slot first.
        if (!player.getOffHandStack().isEmpty() && !player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
            int emptySlot = -1;
            for (int slot = 0; slot < 36; slot++) {
                if (player.getInventory().getStack(slot).isEmpty()) { emptySlot = slot; break; }
            }
            if (emptySlot >= 0) {
                mc.interactionManager.clickSlot(syncId, 45, 0, SlotActionType.PICKUP, player);
                mc.interactionManager.clickSlot(syncId, inventoryIndexToHandlerSlot(emptySlot), 0, SlotActionType.PICKUP, player);
                lastSmartInventoryAction = now;
            }
            return;
        }
        // Equip a Totem from inventory into the offhand without dropping or overwriting items.
        if (!player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
            for (int inventorySlot = 0; inventorySlot < 36; inventorySlot++) {
                if (!player.getInventory().getStack(inventorySlot).isOf(Items.TOTEM_OF_UNDYING)) continue;
                int hotbarSlot;
                if (inventorySlot < 9) {
                    hotbarSlot = inventorySlot;
                } else {
                    hotbarSlot = -1;
                    for (int h = 0; h < 9; h++) {
                        if (player.getInventory().getStack(h).isEmpty()) { hotbarSlot = h; break; }
                    }
                    if (hotbarSlot < 0) hotbarSlot = player.getInventory().getSelectedSlot();
                    mc.interactionManager.clickSlot(syncId, inventoryIndexToHandlerSlot(inventorySlot), hotbarSlot, SlotActionType.SWAP, player);
                }
                mc.interactionManager.clickSlot(syncId, 45, hotbarSlot, SlotActionType.SWAP, player);
                lastSmartInventoryAction = now;
                return;
            }
        }
        // Food automation is intentionally disabled: the offhand is reserved exclusively for Totems.

        // Keep the leading hand empty whenever there is a safe inventory slot available.
        if (!player.getMainHandStack().isEmpty()) {
            int selected = player.getInventory().getSelectedSlot();
            for (int inventorySlot = 9; inventorySlot < 36; inventorySlot++) {
                if (player.getInventory().getStack(inventorySlot).isEmpty()) {
                    mc.interactionManager.clickSlot(syncId, inventorySlot, selected, SlotActionType.SWAP, player);
                    lastSmartInventoryAction = now;
                    return;
                }
            }
            for (int hotbarSlot = 0; hotbarSlot < 9; hotbarSlot++) {
                if (player.getInventory().getStack(hotbarSlot).isEmpty()) {
                    player.getInventory().setSelectedSlot(hotbarSlot);
                    lastSmartInventoryAction = now;
                    return;
                }
            }
        }
        // Keep the selected slot empty, then place the highest-value inventory items in the remaining hotbar slots.
        int lowestHotbarSlot = -1;
        double lowestHotbarScore = Double.POSITIVE_INFINITY;
        for (int hotbarSlot = 0; hotbarSlot < 9; hotbarSlot++) {
            if (hotbarSlot == player.getInventory().getSelectedSlot()) continue;
            double score = inventoryItemScore(player.getInventory().getStack(hotbarSlot));
            if (score < lowestHotbarScore) { lowestHotbarScore = score; lowestHotbarSlot = hotbarSlot; }
        }
        int bestInventorySlot = -1;
        double bestInventoryScore = Double.NEGATIVE_INFINITY;
        for (int inventorySlot = 9; inventorySlot < 36; inventorySlot++) {
            ItemStack stack = player.getInventory().getStack(inventorySlot);
            if (stack.isEmpty()) continue;
            double score = inventoryItemScore(stack);
            if (score > bestInventoryScore) { bestInventoryScore = score; bestInventorySlot = inventorySlot; }
        }
        if (lowestHotbarSlot >= 0 && bestInventorySlot >= 0 && bestInventoryScore > Math.max(10.0, lowestHotbarScore + 25.0)) {
            mc.interactionManager.clickSlot(syncId, bestInventorySlot, lowestHotbarSlot, SlotActionType.SWAP, player);
            lastSmartInventoryAction = now;
            return;
        }
    }

    private static double foodValuePenalty(ItemStack stack) {
        if (stack.isOf(Items.BREAD) || stack.isOf(Items.BAKED_POTATO) || stack.isOf(Items.CARROT)
                || stack.isOf(Items.BEETROOT) || stack.isOf(Items.COOKED_CHICKEN)
                || stack.isOf(Items.COOKED_COD) || stack.isOf(Items.PUMPKIN_PIE)) return 0.0;
        if (stack.isOf(Items.COOKED_BEEF) || stack.isOf(Items.COOKED_PORKCHOP)
                || stack.isOf(Items.COOKED_MUTTON) || stack.isOf(Items.COOKED_RABBIT)) return 25.0;
        if (stack.isOf(Items.GOLDEN_CARROT)) return 100.0;
        return 12.0 + stack.getRarity().ordinal() * 8.0;
    }

    private static int inventoryIndexToHandlerSlot(int index) { return index < 9 ? 36 + index : index; }

    /** Every stack can be sacrificed; custom data, rarity and durability raise its score but do not protect it absolutely. */
    private static int findLowestValueDiscardSlot(ClientPlayerEntity player, int excludedSlot) {
        int selected = -1;
        double lowest = Double.POSITIVE_INFINITY;
        for (int slot = 0; slot < 36; slot++) {
            if (slot == excludedSlot) continue;
            ItemStack stack = player.getInventory().getStack(slot);
            if (stack.isEmpty()) continue;
            double score = inventoryItemScore(stack);
            if (score < lowest) { lowest = score; selected = slot; }
        }
        return selected;
    }

    /**
     * Relative stack value. Count contributes only a small logarithmic bonus:
     * a large stack of disposable wool must never outrank a single diamond,
     * and useful utility items (pearls, rockets, food) are protected.
     */
    private static double inventoryItemScore(ItemStack stack) {
        if (stack.isEmpty()) return 0.0;
        String id = Registries.ITEM.getId(stack.getItem()).getPath().toLowerCase(Locale.ROOT);
        double value;
        if (stack.isOf(Items.ROTTEN_FLESH) || stack.isOf(Items.POISONOUS_POTATO)
                || id.contains("rotten_flesh") || id.contains("poisonous_potato")) value = 1.0;
        else if (id.contains("wool") || id.contains("carpet") || id.contains("dye")
                || id.contains("flower") || id.contains("sapling") || id.contains("leaves")
                || id.contains("seeds") || id.contains("kelp") || id.contains("vine")
                || id.contains("cobweb")) value = 8.0;
        else if (id.contains("dirt") || id.contains("sand") || id.contains("gravel")
                || id.contains("cobblestone") || id.contains("netherrack") || id.contains("tuff")
                || id.contains("deepslate") || id.equals("stone") || id.equals("stick")) value = 12.0;
        else if (id.contains("string") || id.contains("feather") || id.contains("leather")
                || id.contains("bone") || id.contains("flint")) value = 35.0;
        else if (id.contains("coal") || id.contains("charcoal")) value = 90.0;
        else if (id.contains("copper")) value = 180.0;
        else if (id.contains("lapis") || id.contains("redstone") || id.contains("quartz")) value = 350.0;
        else if (id.contains("iron") || id.contains("amethyst")) value = 650.0;
        else if (id.contains("gold")) value = 1100.0;
        else if (id.contains("emerald")) value = 1800.0;
        else if (id.contains("diamond")) value = 2600.0;
        else if (id.contains("netherite") || id.contains("ancient_debris")) value = 4200.0;
        else value = 220.0 + stack.getRarity().ordinal() * 180.0;

        if (stack.isOf(Items.ENDER_PEARL)) value = 9000.0;
        else if (stack.isOf(Items.ENDER_EYE) || stack.isOf(Items.BLAZE_ROD)
                || stack.isOf(Items.FIREWORK_ROCKET)) value = 5000.0;
        else if (stack.isOf(Items.COMPASS) || stack.isOf(Items.CLOCK)) value = 7000.0;
        else if (stack.isOf(Items.TOTEM_OF_UNDYING)) value = 20000.0;
        else if (stack.isOf(Items.ENCHANTED_GOLDEN_APPLE)) value = 19000.0;
        else if (stack.isOf(Items.NETHER_STAR) || stack.isOf(Items.DRAGON_EGG)
                || stack.isOf(Items.BEACON) || stack.isOf(Items.NETHERITE_BLOCK)
                || stack.getItem() instanceof net.minecraft.item.BlockItem blockItem
                    && blockItem.getBlock() instanceof net.minecraft.block.ShulkerBoxBlock) value = 18000.0;
        else if (stack.isOf(Items.GOLDEN_APPLE) || stack.isOf(Items.NETHERITE_INGOT)
                || stack.isOf(Items.ANCIENT_DEBRIS) || stack.isOf(Items.END_CRYSTAL)) value = 15000.0;

        if (stack.get(DataComponentTypes.FOOD) != null) {
            var food = stack.get(DataComponentTypes.FOOD);
            value += 180.0 + food.nutrition() * 25.0 + food.nutrition() * food.saturation() * 12.0;
        }
        if (stack.getMaxDamage() > 0) value += 500.0
                + (1.0 - (double) stack.getDamage() / stack.getMaxDamage()) * 900.0;
        if (stack.hasEnchantments()) value += 1800.0;
        if (stack.getCustomName() != null) value += 1200.0;
        if (stack.get(DataComponentTypes.LORE) != null) value += 900.0;
        if (stack.get(DataComponentTypes.CUSTOM_DATA) != null) value += 900.0;
        // Count is a tiebreaker, never a multiplier of item importance.
        return value + Math.min(120.0, Math.log1p(stack.getCount()) * 18.0);
    }

    private static boolean armorStackStillInInventory(ClientPlayerEntity player, ItemStack previous) {
        if (player == null || previous == null || previous.isEmpty()) return false;
        for (int slot = 0; slot < player.getInventory().size(); slot++) {
            ItemStack candidate = player.getInventory().getStack(slot);
            if (!candidate.isEmpty() && ItemStack.areItemsAndComponentsEqual(candidate, previous)
                    && candidate.getCount() >= previous.getCount()) return true;
        }
        return false;
    }

    private static void checkArmorBreakRescue(ClientPlayerEntity player) {
        boolean armorBroke = false;
        long now = System.currentTimeMillis();
        if (brokenArmorMask != 0 && brokenArmorDetectedAt > 0L && now - brokenArmorDetectedAt >= 180_000L) {
            brokenArmorMask = 0;
            brokenArmorDetectedAt = 0L;
        }
        for (int slot = 0; slot < 4; slot++) {
            ItemStack current = player.getEquippedStack(ARMOR_SLOTS[slot]);
            boolean present = !current.isEmpty();
            int bit = 1 << slot;
            if (previousArmorPresent[slot] && !present && previousArmorMaxDamage[slot] > 0
                    && previousArmorDamage[slot] >= previousArmorMaxDamage[slot] - 1
                    && !armorStackStillInInventory(player, previousArmorStacks[slot])) {
                brokenArmorMask |= bit;
                brokenArmorDetectedAt = now;
                if (armorBreakRescueEnabled) armorBroke = true;
            } else if (present && (brokenArmorMask & bit) != 0) {
                // The exact slot has been re-equipped: the broken-piece marker is cleared.
                brokenArmorMask &= ~bit;
            }
            previousArmorPresent[slot] = present;
            previousArmorStacks[slot] = present ? current.copy() : ItemStack.EMPTY;
            previousArmorDamage[slot] = present ? current.getDamage() : 0;
            previousArmorMaxDamage[slot] = present ? current.getMaxDamage() : 0;
        }
        if (brokenArmorMask == 0) brokenArmorDetectedAt = 0L;
        if (!armorBroke) return;
        if (localStasis == null) {
            feedback("Броня сломалась, но точка спасения не задана. Используй /afp stasisat.", "red");
        } else if (HOST_RUNNING.get()) {
            RESCUE_QUEUE.add(new RescueRequest("HOST", localStasis, "Экстренное спасение: поломка брони"));
            feedback("Обнаружена поломка брони — выполняю экстренное спасение.", "gold");
        } else if (clientConnection != null) {
            sendEscapeRequest("Экстренное спасение: поломка брони");
            feedback("Обнаружена поломка брони — отправлен экстренный запрос спасения.", "gold");
        }
    }

    /** LAN discovery is broadcast-based; it never exposes credentials. */
    private static void startDiscoveryResponder() {
        Thread t = new Thread(() -> {
            try (DatagramSocket socket = new DatagramSocket(null)) {
                socket.setReuseAddress(true);
                socket.bind(new InetSocketAddress(DISCOVERY_PORT));
                socket.setBroadcast(true);
                discoverySocket = socket;
                byte[] buf = new byte[256];
                while (HOST_RUNNING.get() && !socket.isClosed()) {
                    DatagramPacket packet = new DatagramPacket(buf, buf.length);
                    socket.receive(packet);
                    String msg = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8);
                    if ("AFP_DISCOVER".equals(msg)) {
                        Vec3d position = discoveryPosition;
                        String fingerprint = discoveryWorldFingerprint == null ? "UNKNOWN" : discoveryWorldFingerprint;
                        String coords = position == null ? "0|0|0" : String.format(Locale.ROOT, "%.4f|%.4f|%.4f", position.x, position.y, position.z);
                        byte[] reply = ("AFP_HOST|" + PORT + "|" + (localLogin == null ? "Farex" : localLogin)
                                + "|" + fingerprint + "|" + coords).getBytes(StandardCharsets.UTF_8);
                        socket.send(new DatagramPacket(reply, reply.length, packet.getAddress(), packet.getPort()));
                    }
                }
            } catch (IOException e) {
                if (HOST_RUNNING.get()) feedback("LAN discovery: " + e.getMessage(), "red");
            }
        }, "AFP-LAN-discovery");
        t.setDaemon(true); t.start();
    }

    private static void discoverHosts() {
        DISCOVER_ENTRIES.clear();
        relayProximity.clear();
        // Force an immediate POS publish so the Relay recalculates proximity for every /afp discover.
        lastRelayPositionPublish = 0L;
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.execute(() -> {
            DiscoverScreen screen = new DiscoverScreen(mc.currentScreen);
            activeDiscoverScreen = screen;
            mc.setScreen(screen);
        });
        Thread lan = new Thread(AutoFarexPull::discoverLanHosts, "AFP-LAN-search"); lan.setDaemon(true); lan.start();
        Thread relay = new Thread(AutoFarexPull::discoverRelayRooms, "AFP-Relay-search"); relay.setDaemon(true); relay.start();
    }

    private static void refreshDiscoverScreen() {
        DiscoverScreen screen = activeDiscoverScreen;
        if (screen != null) MinecraftClient.getInstance().execute(screen::refreshRows);
    }

    private static void addDiscoverEntry(DiscoverEntry entry) {
        DISCOVER_ENTRIES.removeIf(old -> old.relay == entry.relay && Objects.equals(old.room, entry.room)
                && Objects.equals(old.address, entry.address));
        DISCOVER_ENTRIES.add(entry);
        DiscoverScreen screen = activeDiscoverScreen;
        if (screen != null) MinecraftClient.getInstance().execute(screen::refreshRows);
    }

    private static void discoverLanHosts() {
        Set<String> targets = new LinkedHashSet<>(); targets.add("255.255.255.255");
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface ni = interfaces.nextElement();
                try {
                    if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                    for (InterfaceAddress address : ni.getInterfaceAddresses()) {
                        if (address.getAddress() instanceof Inet4Address && address.getBroadcast() != null) targets.add(address.getBroadcast().getHostAddress());
                    }
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        Vec3d localPosition = discoveryPosition;
        String localFingerprint = discoveryWorldFingerprint;
        Map<String, String> foundHosts = new LinkedHashMap<>();
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true); socket.setSoTimeout(350);
            byte[] ask = "AFP_DISCOVER".getBytes(StandardCharsets.UTF_8);
            for (String target : targets) try { socket.send(new DatagramPacket(ask, ask.length, InetAddress.getByName(target), DISCOVERY_PORT)); } catch (IOException ignored) { }
            long until = System.currentTimeMillis() + 3200;
            while (System.currentTimeMillis() < until) {
                byte[] data = new byte[512]; DatagramPacket response = new DatagramPacket(data, data.length);
                try { socket.receive(response); } catch (java.net.SocketTimeoutException timeout) { continue; }
                String value = new String(response.getData(), response.getOffset(), response.getLength(), StandardCharsets.UTF_8);
                if (value.startsWith("AFP_HOST|")) foundHosts.put(response.getAddress().getHostAddress(), value.substring(9));
            }
            for (Map.Entry<String, String> host : foundHosts.entrySet()) {
                String[] details = host.getValue().split("\\|", 6);
                if (details.length < 6 || localFingerprint == null
                        || !localFingerprint.equals(details[2])) continue;
                String hostLogin = details[1].isBlank() ? "<никнейм>" : details[1];
                String distance = "UNKNOWN";
                if (localPosition != null) {
                    try {
                        double dx = localPosition.x - Double.parseDouble(details[3]);
                        double dy = localPosition.y - Double.parseDouble(details[4]);
                        double dz = localPosition.z - Double.parseDouble(details[5]);
                        distance = "LAN:" + String.format(Locale.ROOT, "%.2f", Math.sqrt(dx * dx + dy * dy + dz * dz));
                    } catch (NumberFormatException ignored) { continue; }
                }
                addDiscoverEntry(new DiscoverEntry(hostLogin, null, host.getKey(), false, true, distance));
            }
            if (foundHosts.isEmpty()) feedback("В локальной сети серверы не найдены.", "yellow");
        } catch (Exception e) { feedback("Не удалось выполнить поиск в локальной сети.", "red"); }
    }

    private static void discoverRelayRooms() {
        if (relayBaseUrl.isBlank()) { feedback("Relay-сервер не настроен.", "yellow"); return; }
        try {
            // Use the live world snapshot maintained on the Minecraft client thread.
            // /rooms is intentionally not used: it contains persistent offline rooms
            // and cannot establish that a Host is online in the same world.
            Vec3d pos = discoveryPosition;
            String world = discoveryWorldFingerprint;
            if (pos == null || world == null) {
                feedback("Не удалось определить текущий мир для Relay Discover. Повтори поиск через секунду.", "yellow");
                return;
            }
            String requestId = UUID.randomUUID().toString().replace("-", "");
            String wsBase = relayBaseUrl.replaceFirst("^https://", "wss://").replaceFirst("^http://", "ws://");
            try (RelayDiscoveryTransport discovery = new RelayDiscoveryTransport(requestId)) {
                discovery.connect(URI.create(wsBase + "/relay?role=discover"));
                discovery.request(world, pos);
                if (!discovery.awaitResults(6, TimeUnit.SECONDS))
                    feedback("Relay не завершил обнаружение за отведённое время. Проверь, что Host онлайн и подключён к Relay.", "yellow");
            }
            refreshDiscoverScreen();
        } catch (Exception e) {
            feedback("Relay сейчас недоступен или не поддерживает Discover: " + e.getMessage(), "red");
        }
    }

    private static final class ClientHostSession {
        final String id, displayName, mode, endpoint, room, address, relayUrl;
        final Set<String> subscriptions = ConcurrentHashMap.newKeySet();
        volatile LineConnection connection;
        volatile boolean authenticated, cancelled;
        ClientHostSession(String id, String displayName, String mode, String endpoint, String room, String address, String relayUrl) {
            this.id=id; this.displayName=displayName; this.mode=mode; this.endpoint=endpoint;
            this.room=room; this.address=address; this.relayUrl=relayUrl;
        }
    }

    private record DiscoverEntry(String name, String room, String address, boolean relay, boolean online, String distance) { }
    private record DiscoverRow(String heading, DiscoverEntry entry) { }

    private static final class DiscoverScreen extends Screen {
        private final Screen parent;
        private TextFieldWidget searchField;
        private final List<ButtonWidget> rowButtons = new ArrayList<>();
        private List<DiscoverRow> rows = new ArrayList<>();
        private int scrollOffset;

        DiscoverScreen(Screen parent) {
            super(Text.literal("AutoFarexPull — Discover"));
            this.parent = parent;
        }

        @Override protected void init() {
            activeDiscoverScreen = this;
            // init() recreates every row button when returning from the password prompt.
            // Invalidate the row cache so refreshRows writes labels into the new widgets.
            rows = new ArrayList<>();
            int center = width / 2;
            searchField = new TextFieldWidget(textRenderer, center - 190, 48, 380, 20, Text.literal("Поиск"));
            searchField.setMaxLength(64);
            searchField.setPlaceholder(Text.literal("Никнейм или номер комнаты"));
            searchField.setChangedListener(value -> { scrollOffset = 0; refreshRows(); });
            addDrawableChild(searchField);
            rowButtons.clear();
            int visible = Math.max(4, Math.min(12, (height - 150) / 27));
            for (int i = 0; i < visible; i++) {
                final int rowIndex = i;
                ButtonWidget button = ButtonWidget.builder(Text.empty(), b -> {
                    int index = scrollOffset + rowIndex;
                    if (index < 0 || index >= rows.size()) return;
                    DiscoverEntry entry = rows.get(index).entry;
                    if (entry == null) return;
                    if (entry.relay) client.setScreen(new ConnectPromptScreen(this, true, entry.room, null));
                    else client.setScreen(new ConnectPromptScreen(this, false, null, entry.address));
                }).dimensions(center - 190, 84 + i * 27, 380, 24).build();
                rowButtons.add(addDrawableChild(button));
            }
            addDrawableChild(ButtonWidget.builder(Text.literal("Подключённые хосты"), b ->
                    client.setScreen(new ConnectedHostsScreen(this)))
                    .dimensions(center - 75, height - 76, 150, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Обновить"), b -> {
                scrollOffset = 0; DISCOVER_ENTRIES.clear(); relayProximity.clear();
                lastRelayPositionPublish = 0L; refreshRows();
                Thread lan = new Thread(AutoFarexPull::discoverLanHosts, "AFP-LAN-refresh"); lan.setDaemon(true); lan.start();
                Thread relay = new Thread(AutoFarexPull::discoverRelayRooms, "AFP-Relay-refresh"); relay.setDaemon(true); relay.start();
            }).dimensions(center - 190, height - 48, 110, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"), b -> { activeDiscoverScreen = null; client.setScreen(parent); })
                    .dimensions(center + 80, height - 48, 110, 20).build());
            refreshRows();
        }

        void refreshRows() {
            String query = searchField == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
            List<DiscoverEntry> entries = new ArrayList<>();
            for (DiscoverEntry entry : DISCOVER_ENTRIES) {
                String distance = entry.relay ? relayDistanceForRoom(entry.room) : entry.distance;
                entries.add(new DiscoverEntry(entry.name, entry.room, entry.address,
                        entry.relay, entry.online, distance));
            }
            entries.removeIf(e -> !query.isEmpty() && !(e.name.toLowerCase(Locale.ROOT).contains(query)
                    || (e.room != null && e.room.toLowerCase(Locale.ROOT).contains(query))));
            entries.sort(Comparator.comparing((DiscoverEntry e) -> !e.online)
                    .thenComparing(e -> e.relay)
                    .thenComparingDouble(e -> distanceRank(e.distance))
                    .thenComparing(e -> e.name.toLowerCase(Locale.ROOT)));
            List<DiscoverRow> next = new ArrayList<>();
            DiscoverEntry last = null;
            if (lastConnectedRoom != null) {
                for (DiscoverEntry e : entries) if (e.relay && lastConnectedRoom.equals(e.room)) { last = e; break; }
                if (last == null) last = new DiscoverEntry(lastConnectedHostName == null ? lastConnectedRoom : lastConnectedHostName,
                        lastConnectedRoom, null, true, false, "UNKNOWN");
            } else if (lastConnectedAddress != null) {
                for (DiscoverEntry e : entries) if (!e.relay && lastConnectedAddress.equals(e.address)) { last = e; break; }
                if (last == null) last = new DiscoverEntry(lastConnectedHostName == null ? lastConnectedAddress : lastConnectedHostName,
                        null, lastConnectedAddress, false, false, "UNKNOWN");
            }
            if (last != null && !query.isEmpty()
                    && !last.name.toLowerCase(Locale.ROOT).contains(query)
                    && (last.room == null || !last.room.toLowerCase(Locale.ROOT).contains(query))) last = null;
            if (last != null) {
                next.add(new DiscoverRow("ПОСЛЕДНИЙ ПОДКЛЮЧЕННЫЙ ХОСТ", null));
                next.add(new DiscoverRow(null, last));
            }
            next.add(new DiscoverRow("ОНЛАЙН ХОСТЫ", null));
            for (DiscoverEntry e : entries) if (e.online) next.add(new DiscoverRow(null, e));
            next.add(new DiscoverRow("ОФФЛАЙН ХОСТЫ", null));
            for (DiscoverEntry e : entries) if (!e.online) next.add(new DiscoverRow(null, e));
            // Avoid rebuilding identical buttons on every Relay PROX_DONE packet.
            if (next.equals(rows)) return;
            rows = next;
            scrollOffset = Math.max(0, Math.min(scrollOffset, Math.max(0, rows.size() - rowButtons.size())));
            for (int i = 0; i < rowButtons.size(); i++) {
                int index = scrollOffset + i;
                ButtonWidget button = rowButtons.get(i);
                if (index >= rows.size()) { button.setMessage(Text.empty()); button.active = false; button.visible = false; continue; }
                DiscoverRow row = rows.get(index);
                if (row.heading != null) {
                    button.setMessage(Text.empty());
                    button.active = false;
                    button.visible = false;
                } else {
                    button.visible = true;
                    DiscoverEntry e = row.entry;
                    String distance = e.relay ? distanceLabel(e.distance) : "";
                    var label = Text.literal(e.relay ? "[ INT ] " : "[ LAN ] ")
                            .styled(style -> style.withColor(e.relay ? 0x55CCFF : 0x55FF88).withBold(true));
                    label.append(Text.literal(e.online ? "[ONLINE] " : "[OFFLINE] ")
                            .styled(style -> style.withColor(e.online ? 0x55FF55 : 0xFF7777)));
                    label.append(Text.literal(e.name).styled(style -> style.withColor(0xFFFFFF)));
                    if (e.room != null) label.append(Text.literal("  •  " + e.room).styled(style -> style.withColor(0xAAAAAA)));
                    if (!distance.isEmpty()) label.append(Text.literal("  •  " + distance).styled(style -> style.withColor(0xFFCC66)));
                    button.setMessage(label);
                    button.active = true;
                }
            }
        }

        private static String relayDistanceForRoom(String room) {
            if (room == null) return "UNKNOWN";
            return relayProximity.getOrDefault(room, "UNKNOWN");
        }

        private static double distanceRank(String value) {
            if (value == null) return Double.POSITIVE_INFINITY;
            String bucket = value.contains(":") ? value.substring(0, value.indexOf(':')) : value;
            // Only coarse categories are received from Relay; never expect or render exact distances.
            return switch (bucket) {
                case "LAN" -> 0.0;
                case "NEAR" -> 1.0;
                case "MEDIUM" -> 2.0;
                case "FAR" -> 3.0;
                default -> Double.POSITIVE_INFINITY;
            };
        }
        private static String distanceLabel(String value) {
            String bucket = value.contains(":") ? value.substring(0, value.indexOf(':')) : value;
            return switch (bucket) {
                case "LAN" -> "ЛОКАЛЬНАЯ СЕТЬ";
                case "NEAR" -> "БЛИЗКО";
                case "MEDIUM" -> "СРЕДНЕ";
                case "FAR" -> "ДАЛЕКО";
                default -> "ДИСТАНЦИЯ НЕИЗВЕСТНА";
            };
        }

        @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
            if (verticalAmount != 0 && !rows.isEmpty()) {
                scrollOffset = Math.max(0, Math.min(Math.max(0, rows.size() - rowButtons.size()),
                        scrollOffset + (verticalAmount < 0 ? 1 : -1)));
                refreshRows();
                return true;
            }
            return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            super.render(context, mouseX, mouseY, delta);
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 20, 0xFFFFFFFF);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("ПОИСК ХОСТОВ  •  ЛОКАЛЬНАЯ СЕТЬ + ИНТЕРНЕТ"),
                    width / 2, 72, 0xFFAAAAAA);
            for (int i = 0; i < rowButtons.size(); i++) {
                int index = scrollOffset + i;
                if (index >= rows.size()) continue;
                DiscoverRow row = rows.get(index);
                if (row.entry == null) {
                    context.drawCenteredTextWithShadow(textRenderer, Text.literal(row.heading),
                            width / 2, 89 + i * 27, 0xFFCC66);
                    continue;
                }
                // Transport and online state are included in each clickable row label.
            }
        }

        @Override public void close() {
            activeDiscoverScreen = null;
            client.setScreen(parent);
        }
    }

    private static final class ConnectedHostsScreen extends Screen {
        private final Screen parent;
        private final List<ButtonWidget> activateButtons = new ArrayList<>();
        private final List<ButtonWidget> disconnectButtons = new ArrayList<>();
        private List<ClientHostSession> rows = new ArrayList<>();
        private int scrollOffset;
        ConnectedHostsScreen(Screen parent) { super(Text.literal("Подключённые хосты")); this.parent = parent; }
        @Override protected void init() {
            int center = width / 2;
            activateButtons.clear(); disconnectButtons.clear();
            int visible = Math.max(3, Math.min(10, (height - 120) / 30));
            for (int i=0;i<visible;i++) {
                final int row=i;
                activateButtons.add(addDrawableChild(ButtonWidget.builder(Text.empty(), b -> {
                    int index=scrollOffset+row;
                    if(index<rows.size()) activateClientSession(rows.get(index).id);
                }).dimensions(center-190, 62+i*30, 285, 24).build()));
                disconnectButtons.add(addDrawableChild(ButtonWidget.builder(Text.literal("Отключиться"), b -> {
                    int index=scrollOffset+row;
                    if(index<rows.size()) disconnectClientSession(rows.get(index).id, true);
                }).dimensions(center+100, 62+i*30, 90, 24).build()));
            }
            addDrawableChild(ButtonWidget.builder(Text.literal("Обновить"), b -> refreshRows())
                    .dimensions(center-190,height-42,90,20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Назад"), b -> client.setScreen(parent))
                    .dimensions(center+100,height-42,90,20).build());
            refreshRows();
        }
        void refreshRows() {
            rows = CLIENT_HOST_SESSIONS.values().stream()
                    .sorted(Comparator.comparing(s -> s.displayName.toLowerCase(Locale.ROOT))).toList();
            scrollOffset = Math.max(0, Math.min(scrollOffset, Math.max(0, rows.size()-activateButtons.size())));
            for(int i=0;i<activateButtons.size();i++) {
                int index=scrollOffset+i;
                ButtonWidget activate=activateButtons.get(i), drop=disconnectButtons.get(i);
                if(index>=rows.size()) { activate.visible=false; activate.active=false; drop.visible=false; drop.active=false; continue; }
                ClientHostSession s=rows.get(index);
                boolean active=Objects.equals(activeClientSessionId,s.id);
                activate.visible=true; activate.active=s.authenticated&&!active;
                activate.setMessage(Text.literal((active?"● АКТИВЕН  ":"")+(s.authenticated?"● ":"○ ")+s.displayName
                        +"  ["+s.mode+"]  "+s.endpoint));
                drop.visible=true; drop.active=true;
            }
        }
        @Override public boolean mouseScrolled(double mouseX,double mouseY,double horizontalAmount,double verticalAmount) {
            if(verticalAmount!=0&&!rows.isEmpty()) {
                scrollOffset=Math.max(0,Math.min(Math.max(0,rows.size()-activateButtons.size()),scrollOffset+(verticalAmount<0?1:-1)));
                refreshRows(); return true;
            }
            return super.mouseScrolled(mouseX,mouseY,horizontalAmount,verticalAmount);
        }
        @Override public void render(DrawContext context,int mouseX,int mouseY,float delta) {
            super.render(context,mouseX,mouseY,delta);
            context.drawCenteredTextWithShadow(textRenderer,title,width/2,24,0xFFFFFFFF);
            if(rows.isEmpty()) context.drawCenteredTextWithShadow(textRenderer,Text.literal("Нет подключённых Host-сессий"),width/2,height/2,0xFFAAAAAA);
        }
        @Override public void close() { client.setScreen(parent); }
    }

    private static void loadRelayConfig() {
        try {
            Path file = FabricLoader.getInstance().getConfigDir().resolve("autofarexpull-relay.txt");
            if (Files.exists(file)) relayBaseUrl = normalizeRelayBase(Files.readString(file, StandardCharsets.UTF_8).trim());
            else relayBaseUrl = "https://autofarexpull.onrender.com";
        } catch (Exception e) { System.out.println(TAG + "Could not load relay config: " + e.getMessage()); }
    }
    private static void saveRelayConfig() throws IOException {
        Path file = FabricLoader.getInstance().getConfigDir().resolve("autofarexpull-relay.txt");
        Files.createDirectories(file.getParent()); Files.writeString(file, relayBaseUrl, StandardCharsets.UTF_8);
    }
    private static String normalizeRelayBase(String value) {
        String url = value.trim().replaceAll("/+$", "");
        if (url.startsWith("wss://")) url = "https://" + url.substring(6);
        if (url.startsWith("ws://")) url = "http://" + url.substring(5);
        URI uri = URI.create(url);
        if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null || !uri.getRawPath().isEmpty() || uri.getRawQuery() != null || uri.getRawFragment() != null)
            throw new IllegalArgumentException("Expected http(s) URL");
        return url;
    }
    private static URI relayWebSocketUri(String role, String room, String name) {
        return relayWebSocketUri(role, room, name, null);
    }
    private static URI relayWebSocketUri(String role, String room, String name, String ownerToken) {
        String base = relayBaseUrl.startsWith("https://") ? "wss://" + relayBaseUrl.substring(8) : "ws://" + relayBaseUrl.substring(7);
        String uri = base + "/relay?protocol=2&role=" + role + "&room=" + encode(room) + "&name=" + encode(name);
        if (ownerToken != null) uri += "&owner=" + encode(ownerToken);
        return URI.create(uri);
    }
    private static String relayServerScopeHash() {
        try {
            MinecraftClient mc = MinecraftClient.getInstance();
            ServerInfo server = mc == null ? null : mc.getCurrentServerEntry();
            if (server == null || server.address == null || server.address.isBlank()) return null;
            String canonical = server.address.trim().toLowerCase(Locale.ROOT);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ignored) { return null; }
    }
    private static void handleRelayGlobalEvent(String originRoom, String eventId, String authenticatedPayload) {
        if (originRoom == null || !originRoom.matches("[A-Z0-9]{4,16}") || eventId == null
                || !eventId.matches("[A-Za-z0-9_-]{8,64}") || authenticatedPayload == null
                || authenticatedPayload.length() > 3000) return;
        while (RELAY_GLOBAL_EVENTS.size() >= 128) RELAY_GLOBAL_EVENTS.poll();
        RELAY_GLOBAL_EVENTS.offer(originRoom + "|" + eventId + "|" + authenticatedPayload);
    }

    private static void trimRelayGlobalEventSeen() {
        if (RELAY_GLOBAL_EVENT_SEEN.size() <= 256) return;
        String oldestKey = null;
        long oldestAt = Long.MAX_VALUE;
        for (Map.Entry<String, Long> entry : RELAY_GLOBAL_EVENT_SEEN.entrySet()) {
            if (entry.getValue() < oldestAt) {
                oldestAt = entry.getValue();
                oldestKey = entry.getKey();
            }
        }
        if (oldestKey != null) RELAY_GLOBAL_EVENT_SEEN.remove(oldestKey);
    }

    private static void tickRelayGlobalEvents(MinecraftClient mc) {
        RelayHostTransport activeRelay = relayHostTransport;
        if (HOST_RUNNING.get() && activeRelay != null) activeRelay.refreshBusScope();
        if (mc == null || !HOST_RUNNING.get() || mc.player == null || mc.world == null) {
            RELAY_GLOBAL_EVENTS.clear();
            return;
        }
        long now = System.currentTimeMillis();
        RELAY_GLOBAL_EVENT_SEEN.entrySet().removeIf(entry -> now - entry.getValue() > 60_000L);
        PEARL_OBSERVER_QUERIES.entrySet().removeIf(entry -> now - entry.getValue().startedAt > 5000L);
        lastPearlObserverQueryAt.entrySet().removeIf(entry -> now - entry.getValue() > 60_000L);
        String queued;
        while ((queued = RELAY_GLOBAL_EVENTS.poll()) != null) {
            String[] outer = queued.split("\\|", 3);
            if (outer.length != 3 || outer[0].equals(hostRelayRoom)) continue;
            String[] event = outer[2].split("\\|", 16);
            String dedupe = outer[0] + ":" + outer[1];
            if (RELAY_GLOBAL_EVENT_SEEN.containsKey(dedupe)) continue;
            long timestamp;
            try { timestamp = Long.parseLong(event.length > 1 ? event[1] : ""); }
            catch (NumberFormatException ignored) { continue; }
            if (timestamp < now - 30_000L || timestamp > now + 30_000L) continue;
            String expectedScope = relayServerScopeHash();
            if (expectedScope == null) continue;

            if (event.length == 15 && "AFP_PEARL_OBSERVER_DISCOVER_V1".equals(event[0])) {
                int sx, sz, sy, cx, cz, bx, bz;
                boolean hasCandidate;
                try {
                    sx = Integer.parseInt(event[7]); sz = Integer.parseInt(event[8]); sy = Integer.parseInt(event[9]);
                    cx = Integer.parseInt(event[10]); cz = Integer.parseInt(event[11]);
                    if (!"true".equals(event[12]) && !"false".equals(event[12])) continue;
                    hasCandidate = Boolean.parseBoolean(event[12]);
                    bx = Integer.parseInt(event[13]); bz = Integer.parseInt(event[14]);
                } catch (NumberFormatException ignored) { continue; }
                if (!expectedScope.equals(event[2]) || !event[3].equals(pearlServerFingerprint(mc))
                        || !event[4].matches("[A-Za-z0-9_-]{8,64}") || !event[5].equals(outer[0])
                        || !event[6].equals(mc.world.getRegistryKey().getValue().toString())
                        || sx < -1_875_000 || sx > 1_875_000 || sz < -1_875_000 || sz > 1_875_000 || sy < -4096 || sy > 4096
                        || (hasCandidate && (cx < -1_875_000 || cx > 1_875_000 || cz < -1_875_000 || cz > 1_875_000))
                        || bx < -30_000_000 || bx > 30_000_000 || bz < -30_000_000 || bz > 30_000_000
                        || (bx >> 4) != sx || (bz >> 4) != sz
                        || !mc.world.isChunkLoaded(sx, sz)
                        || (hasCandidate && !mc.world.isChunkLoaded(cx, cz))) continue;
                BlockPos exactStasis = new BlockPos(bx, sy, bz);
                if (mc.player.getEntityPos().squaredDistanceTo(Vec3d.ofCenter(exactStasis)) > 256.0) continue;
                RELAY_GLOBAL_EVENT_SEEN.put(dedupe, now);
                trimRelayGlobalEventSeen();
                String available = "AFP_PEARL_OBSERVER_AVAILABLE_V1|" + now + "|" + expectedScope
                        + "|" + event[3] + "|" + event[4] + "|" + event[5] + "|" + event[6]
                        + "|" + sx + "|" + sz + "|" + sy + "|" + cx + "|" + cz + "|" + hasCandidate
                        + "|" + bx + "|" + bz;
                RelayHostTransport relay = relayHostTransport;
                if (relay != null) relay.publishGlobalEventToRoom(UUID.randomUUID().toString().replace("-", ""), available, outer[0]);
                continue;
            }

            if (event.length == 15 && "AFP_PEARL_OBSERVER_AVAILABLE_V1".equals(event[0])) {
                int sx, sz, sy, cx, cz, bx, bz;
                boolean hasCandidate;
                try {
                    sx = Integer.parseInt(event[7]); sz = Integer.parseInt(event[8]); sy = Integer.parseInt(event[9]);
                    cx = Integer.parseInt(event[10]); cz = Integer.parseInt(event[11]);
                    if (!"true".equals(event[12]) && !"false".equals(event[12])) continue;
                    hasCandidate = Boolean.parseBoolean(event[12]);
                    bx = Integer.parseInt(event[13]); bz = Integer.parseInt(event[14]);
                } catch (NumberFormatException ignored) { continue; }
                PearlObserverQuery query = PEARL_OBSERVER_QUERIES.values().stream()
                        .filter(value -> value.queryId.equals(event[4])).findFirst().orElse(null);
                if (query == null || query.chosenRoom != null || !query.expectedRooms.contains(outer[0])
                        || !event[5].equals(hostRelayRoom) || !expectedScope.equals(event[2])
                        || !query.scopeHash.equals(event[2]) || !query.serverHash.equals(event[3])
                        || !query.serverHash.equals(pearlServerFingerprint(mc))
                        || !query.dimension.equals(mc.world.getRegistryKey().getValue().toString())
                        || !query.dimension.equals(event[6])
                        || sx != (query.stasis.getX() >> 4) || sz != (query.stasis.getZ() >> 4) || sy != query.stasis.getY()
                        || hasCandidate != (query.candidate != null)
                        || cx != (query.candidate == null ? -1 : BlockPos.ofFloored(query.candidate).getX() >> 4)
                        || cz != (query.candidate == null ? -1 : BlockPos.ofFloored(query.candidate).getZ() >> 4)
                        || bx != query.stasis.getX() || bz != query.stasis.getZ()) continue;
                RELAY_GLOBAL_EVENT_SEEN.put(dedupe, now);
                trimRelayGlobalEventSeen();
                query.chosenRoom = outer[0];
                boolean queryHasCandidate = query.candidate != null;
                Vec3d candidate = queryHasCandidate ? query.candidate : new Vec3d(0.0, 0.0, 0.0);
                String verify = "AFP_PEARL_VERIFY_QUERY_V1|" + now + "|" + query.scopeHash + "|"
                        + query.serverHash + "|" + query.queryId + "|" + hostRelayRoom + "|" + query.peerName
                        + "|" + query.dimension + "|" + query.stasis.getX() + "|" + query.stasis.getY()
                        + "|" + query.stasis.getZ() + "|" + candidate.x + "|" + candidate.y + "|"
                        + candidate.z + "|" + queryHasCandidate + "|" + query.candidateId;
                RelayHostTransport relay = relayHostTransport;
                if (relay != null) relay.publishGlobalEventToRoom(UUID.randomUUID().toString().replace("-", ""), verify, outer[0]);
                continue;
            }

            if ((event.length == 15 || event.length == 16) && "AFP_PEARL_VERIFY_QUERY_V1".equals(event[0])) {
                int sx, sy, sz;
                double px, py, pz;
                boolean hasCandidate;
                String expectedPearlId = event.length == 16 ? event[15] : "-";
                if (!"-".equals(expectedPearlId) && !expectedPearlId.matches("[0-9a-fA-F-]{36}")) continue;
                try {
                    sx = Integer.parseInt(event[8]); sy = Integer.parseInt(event[9]); sz = Integer.parseInt(event[10]);
                    px = Double.parseDouble(event[11]); py = Double.parseDouble(event[12]); pz = Double.parseDouble(event[13]);
                    if (!"true".equals(event[14]) && !"false".equals(event[14])) continue;
                    hasCandidate = Boolean.parseBoolean(event[14]);
                } catch (NumberFormatException ignored) { continue; }
                if (!hasCandidate && !"-".equals(expectedPearlId)) continue;
                String ownerName = event[6];
                BlockPos stasis = new BlockPos(sx, sy, sz);
                Vec3d candidate = new Vec3d(px, py, pz);
                String status = "UNKNOWN";
                String matchedPearlId = "-";
                boolean safeCoordinates = sx >= -30_000_000 && sx <= 30_000_000 && sy >= -4096 && sy <= 4096
                        && sz >= -30_000_000 && sz <= 30_000_000
                        && Double.isFinite(px) && Double.isFinite(py) && Double.isFinite(pz)
                        && Math.abs(px) <= 30_000_000 && Math.abs(py) <= 4096 && Math.abs(pz) <= 30_000_000;
                if (expectedScope.equals(event[2]) && event[3].equals(pearlServerFingerprint(mc))
                        && event[4].matches("[A-Za-z0-9_-]{8,64}") && event[5].equals(outer[0])
                        && ownerName.matches("[A-Za-z0-9_.-]{1,16}")
                        && event[7].equals(mc.world.getRegistryKey().getValue().toString())
                        && safeCoordinates && mc.world.isChunkLoaded(sx >> 4, sz >> 4)
                        && isValidStasisBlock(mc.world.getBlockState(stasis))
                        && (hasCandidate || hasStasisBubbleColumn(mc.world, stasis, 4))) {
                    if (hasCandidate && candidate.squaredDistanceTo(Vec3d.ofCenter(stasis)) <= 64.0
                            && hasStasisBubbleColumn(mc.world, BlockPos.ofFloored(candidate), 1)
                            && mc.world.isChunkLoaded(BlockPos.ofFloored(candidate).getX() >> 4,
                            BlockPos.ofFloored(candidate).getZ() >> 4)) {
                        Box exact = Box.of(candidate, 1.5, 1.5, 1.5);
                        List<EnderPearlEntity> matches = mc.world.getEntitiesByClass(EnderPearlEntity.class, exact, pearl -> {
                            net.minecraft.entity.Entity owner = pearl.getOwner();
                            return owner != null && owner.getName().getString().equalsIgnoreCase(ownerName)
                                    && pearl.getEntityPos().squaredDistanceTo(candidate) <= 0.75
                                    && ("-".equals(expectedPearlId) || pearl.getUuid().toString().equals(expectedPearlId));
                        });
                        if (!matches.isEmpty()) {
                            status = "READY";
                            matchedPearlId = matches.get(0).getUuid().toString();
                        }
                    } else if (!hasCandidate
                            && mc.player.getEntityPos().squaredDistanceTo(Vec3d.ofCenter(stasis)) <= 256.0) {
                        Box chamber = Box.of(Vec3d.ofCenter(stasis), 8.0, 8.0, 8.0);
                        List<EnderPearlEntity> pearls = mc.world.getEntitiesByClass(EnderPearlEntity.class, chamber, pearl -> true);
                        boolean unresolved = false;
                        for (EnderPearlEntity pearl : pearls) {
                            net.minecraft.entity.Entity owner = pearl.getOwner();
                            if (owner == null) unresolved = true;
                            else if (owner.getName().getString().equalsIgnoreCase(ownerName)) { status = "READY"; break; }
                        }
                        if ("UNKNOWN".equals(status) && !unresolved) status = "EMPTY";
                    }
                }
                RELAY_GLOBAL_EVENT_SEEN.put(dedupe, now);
                trimRelayGlobalEventSeen();
                String result = "AFP_PEARL_VERIFY_RESULT_V1|" + now + "|" + expectedScope + "|"
                        + pearlServerFingerprint(mc) + "|" + event[4] + "|" + event[5] + "|"
                        + ownerName + "|" + status + "|" + matchedPearlId;
                RelayHostTransport relay = relayHostTransport;
                if (relay != null) relay.publishGlobalEventToRoom(UUID.randomUUID().toString().replace("-", ""), result, outer[0]);
                continue;
            }

            if ((event.length == 8 || event.length == 9) && "AFP_PEARL_VERIFY_RESULT_V1".equals(event[0])) {
                PearlObserverQuery query = PEARL_OBSERVER_QUERIES.values().stream()
                        .filter(value -> value.queryId.equals(event[4])).findFirst().orElse(null);
                String status = event[7];
                String observedPearlId = event.length == 9 ? event[8] : "-";
                if (("READY".equals(status) && !observedPearlId.matches("[0-9a-fA-F-]{36}"))
                        || (!"READY".equals(status) && !"-".equals(observedPearlId))) continue;
                if (query == null || query.chosenRoom == null || !query.chosenRoom.equals(outer[0])
                        || !event[5].equals(hostRelayRoom) || !query.peerName.equals(event[6])
                        || !expectedScope.equals(event[2]) || !query.scopeHash.equals(event[2])
                        || !query.serverHash.equals(event[3]) || !query.serverHash.equals(pearlServerFingerprint(mc))
                        || !query.dimension.equals(mc.world.getRegistryKey().getValue().toString())
                        || !Set.of("READY", "EMPTY", "UNKNOWN").contains(status)) continue;
                RELAY_GLOBAL_EVENT_SEEN.put(dedupe, now);
                trimRelayGlobalEventSeen();
                ClientPeer peer = PEERS.values().stream().filter(value -> value.name.equalsIgnoreCase(query.peerName)).findFirst().orElse(null);
                boolean sameCandidate = peer != null && (query.candidate == null ? peer.pearlPos == null
                        : peer.pearlPos != null && peer.pearlPos.squaredDistanceTo(query.candidate) <= 4.0);
                if (peer != null && query.sourceStatus.equals(peer.pearlStatus) && Objects.equals(peer.stasis, query.stasis)
                        && sameCandidate && query.serverHash.equals(pearlServerFingerprint(mc))) {
                    if ("READY".equals(status) && !"-".equals(query.candidateId)
                            && !observedPearlId.equals(query.candidateId)) status = "UNKNOWN";
                    if (peer.pearlTrajectoryExpected && "READY".equals(status)
                            && !observedPearlId.equals(peer.pearlTrajectoryCandidateId)) status = "UNKNOWN";
                    peer.remotePearlStatus = status;
                    peer.lastRemotePearlAt = now;
                }
                PEARL_OBSERVER_QUERIES.remove(query.peerName, query);
                continue;
            }

            if (event.length == 5 && "AFP_CREATIVE_HINT_V1".equals(event[0])) {
                String hintedCommand = event[4].toLowerCase(Locale.ROOT);
                if (!expectedScope.equals(event[2]) || !event[3].equals(pearlServerFingerprint(mc))
                        || !Set.of("gamemode", "gm").contains(hintedCommand)) continue;
                RELAY_GLOBAL_EVENT_SEEN.put(dedupe, now);
                trimRelayGlobalEventSeen();
                creativeCommandHint = hintedCommand;
                creativeCommandHintServerHash = event[3];
                continue;
            }

            if (event.length == 6 && "AFP_HOME_COOLDOWN_QUERY_V1".equals(event[0])) {
                if (!homeCooldownSharingEnabled) continue;
                if (!expectedScope.equals(event[2]) || !event[3].equals(pearlServerFingerprint(mc))
                        || !event[4].matches("[A-Za-z0-9_-]{8,64}")
                        || !event[5].equals(outer[0]) || hostRelayRoom == null) continue;
                RELAY_GLOBAL_EVENT_SEEN.put(dedupe, now);
                trimRelayGlobalEventSeen();
                long cachedUntil = HOME_COOLDOWN_UNTIL.getOrDefault(event[3], 0L);
                if (cachedUntil <= now || cachedUntil - now > 86_401_000L) cachedUntil = 0L;
                String report = "AFP_HOME_COOLDOWN_REPORT_V1|" + now + "|" + expectedScope
                        + "|" + event[3] + "|" + event[4] + "|" + cachedUntil + "|" + event[5];
                RelayHostTransport relay = relayHostTransport;
                if (relay != null) relay.publishGlobalEventToRoom(UUID.randomUUID().toString().replace("-", ""), report, outer[0]);
                continue;
            }

            if (event.length == 7 && "AFP_HOME_COOLDOWN_REPORT_V1".equals(event[0])) {
                if (!homeCooldownSharingEnabled) continue;
                CooldownQuorum quorum = activeCooldownQuorum;
                long reportedUntil;
                try { reportedUntil = Long.parseLong(event[5]); } catch (NumberFormatException ignored) { continue; }
                if (quorum == null || now - quorum.startedAt > 4000L || !event[4].equals(quorum.queryId)
                        || !event[6].equals(hostRelayRoom) || !expectedScope.equals(event[2]) || !quorum.scopeHash.equals(event[2])
                        || !quorum.serverHash.equals(event[3]) || !quorum.expectedRooms.contains(outer[0])
                        || reportedUntil < 0L || (reportedUntil > now && reportedUntil - now > 86_401_000L)) continue;
                RELAY_GLOBAL_EVENT_SEEN.put(dedupe, now);
                trimRelayGlobalEventSeen();
                quorum.reports.putIfAbsent(outer[0], reportedUntil);
                continue;
            }

            if ((event.length == 4 && "AFP_HOME_COOLDOWN_V1".equals(event[0]))
                    || (event.length == 5 && "AFP_HOME_COOLDOWN_V2".equals(event[0]))) {
                if (!homeCooldownSharingEnabled) continue;
                String cacheServerHash;
                long until;
                try {
                    if ("AFP_HOME_COOLDOWN_V2".equals(event[0])) {
                        if (!expectedScope.equals(event[2])) continue;
                        cacheServerHash = event[3];
                        until = Long.parseLong(event[4]);
                    } else {
                        // Backward compatibility: v1 carried only the salted cache fingerprint.
                        cacheServerHash = event[2];
                        until = Long.parseLong(event[3]);
                    }
                } catch (NumberFormatException ignored) { continue; }
                if (!cacheServerHash.equals(pearlServerFingerprint(mc))
                        || !cacheServerHash.matches("[a-f0-9]{64}")
                        || until <= now || until - now > 86_401_000L) continue;
                RELAY_GLOBAL_EVENT_SEEN.put(dedupe, now);
                trimRelayGlobalEventSeen();
                if (mergeHomeCooldown(cacheServerHash, until)) {
                    String frame = "COOLDOWN|" + cacheServerHash + "|" + until;
                    for (ClientPeer peer : PEERS.values()) try { peer.connection.writeLine(frame); } catch (Exception ignored) { }
                }
                continue;
            }

            if (event.length != 6 || !"AFP_PANIC_V1".equals(event[0])
                    || !Set.of("MANUAL", "DAMAGE", "BLOCK_BREAK", "WATCHDOG", "GENERAL").contains(event[4])
                    || !expectedScope.equals(event[2])) continue;
            String sourceName = event[3].replaceAll("[^A-Za-z0-9_.-]", "_");
            if (sourceName.isBlank()) sourceName = "Host";
            String message = event[5].replace('|', '/').replaceAll("[\\r\\n]", " ").trim();
            if (message.isBlank()) continue;
            RELAY_GLOBAL_EVENT_SEEN.put(dedupe, now);
            trimRelayGlobalEventSeen();
            broadcastHostAlertFromRelay("[" + event[4] + "] Тревога от Host " + sourceName
                    + " (комната " + outer[0] + "): " + message);
        }
        String currentCooldownServerHash = pearlServerFingerprint(mc);
        if (!Objects.equals(lastCooldownQuorumServerHash, currentCooldownServerHash)) {
            activeCooldownQuorum = null;
            lastCooldownQuorumServerHash = currentCooldownServerHash;
            lastCooldownQuorumQueryAt = 0L;
        }
        finishSharedHomeCooldownQuorum(now);
        if (homeCooldownSharingEnabled && activeCooldownQuorum == null && now - lastCooldownQuorumQueryAt >= 60_000L) {
            RelayHostTransport relay = relayHostTransport;
            if (relay != null && relay.busPeerCount() > 0) {
                String scope = relayServerScopeHash();
                String serverHash = currentCooldownServerHash;
                Set<String> peers = relay.busPeerRooms();
                if (scope != null && serverHash != null && !peers.isEmpty() && hostRelayRoom != null) {
                    CooldownQuorum quorum = new CooldownQuorum(UUID.randomUUID().toString().replace("-", ""),
                            scope, serverHash, now, peers);
                    activeCooldownQuorum = quorum;
                    lastCooldownQuorumQueryAt = now;
                    String query = "AFP_HOME_COOLDOWN_QUERY_V1|" + now + "|" + scope + "|" + serverHash
                            + "|" + quorum.queryId + "|" + hostRelayRoom;
                    relay.publishGlobalEvent(quorum.queryId, query);
                }
            }
        }
    }

    private static void finishSharedHomeCooldownQuorum(long now) {
        if (!homeCooldownSharingEnabled) { activeCooldownQuorum = null; return; }
        CooldownQuorum quorum = activeCooldownQuorum;
        if (quorum == null || now - quorum.startedAt < 2500L) return;
        activeCooldownQuorum = null;
        int required = quorum.expectedRooms.size() / 2 + 1;
        long bestExpiry = 0L;
        int bestVotes = 0;
        // A positive, unexpired cache is a confirmation that this Host has
        // independently observed the server's /home cooldown. Expiry timestamps
        // naturally differ because Hosts receive rejection messages at different times.
        for (long report : quorum.reports.values()) {
            if (report > now) {
                bestVotes++;
                bestExpiry = Math.max(bestExpiry, report);
            }
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        if (bestVotes >= required && mc != null && mc.world != null
                && quorum.scopeHash.equals(relayServerScopeHash())
                && quorum.serverHash.equals(pearlServerFingerprint(mc))
                && mergeHomeCooldown(quorum.serverHash, bestExpiry)) {
            String frame = "COOLDOWN|" + quorum.serverHash + "|" + bestExpiry;
            for (ClientPeer peer : PEERS.values()) try { peer.connection.writeLine(frame); } catch (Exception ignored) { }
            if (homeRecoveryActive && homeRecoveryCooldownPending)
                homeRecoveryNextActionAt = Math.max(homeRecoveryNextActionAt, bestExpiry);
            feedback("Подтвердил задержку /home по большинству уникальных AFP Host-комнат (" + bestVotes + "/" + quorum.expectedRooms.size() + ").", "aqua");
        }
    }

    private static String ensureRelayIdentity() throws IOException {
        if (relayRoomCode == null || relayOwnerToken == null) {
            relayRoomCode = newRoomCode();
            relayOwnerToken = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
            saveRelaySession();
        }
        return relayRoomCode;
    }
    private static Path relaySessionFile() { return FabricLoader.getInstance().getConfigDir().resolve("autofarexpull-relay-sessions.properties"); }    private static String relaySessionKey() {
        try { byte[] hash = MessageDigest.getInstance("SHA-256").digest(relayBaseUrl.getBytes(StandardCharsets.UTF_8)); return "relay." + HexFormat.of().formatHex(hash); }        catch (Exception e) { throw new IllegalStateException(e); }
    }
    private static synchronized void loadRelaySession() {
        try {
            Properties props = new Properties(); Path file = relaySessionFile();
            if (Files.exists(file)) try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { props.load(r); }
            String key = relaySessionKey(); relayRoomCode = props.getProperty(key + ".room"); relayOwnerToken = props.getProperty(key + ".owner");
            if (relayRoomCode != null && !relayRoomCode.matches("[A-Z0-9]{6,16}")) relayRoomCode = null;
            if (relayOwnerToken != null && !relayOwnerToken.matches("[A-Fa-f0-9]{32,128}")) relayOwnerToken = null;
        } catch (Exception e) { feedback("[Relay] Не удалось загрузить сохранённую комнату: " + e.getMessage(), "red"); }
    }
    private static synchronized void saveRelaySession() throws IOException {        Properties props = new Properties(); Path file = relaySessionFile();
        if (Files.exists(file)) try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { props.load(r); }        String key = relaySessionKey(); props.setProperty(key + ".room", relayRoomCode); props.setProperty(key + ".owner", relayOwnerToken);
        Files.createDirectories(file.getParent()); try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) { props.store(w, "AutoFarexPull persistent Relay identities"); }
    }
    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    private static String newRoomCode() {
        final String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        StringBuilder out = new StringBuilder(6); for (int i = 0; i < 6; i++) out.append(alphabet.charAt(RANDOM.nextInt(alphabet.length()))); return out.toString();
    }
    private static void startRelayHost() {
        if (relayBaseUrl.isBlank()) { feedback("[Relay] Не настроен. LAN работает; настрой Render: /afp relay set <https://server>", "yellow"); return; }
        Thread t = new Thread(() -> {
            while (HOST_RUNNING.get()) {
                RelayHostTransport transport = new RelayHostTransport();
                try {
                    String room = ensureRelayIdentity();
                    transport.connect(relayWebSocketUri("host", room, currentPlayerName(), relayOwnerToken));
                    if (!HOST_RUNNING.get()) { transport.close(); return; }
                    relayHostTransport = transport; hostRelayRoom = room;
                    feedback("[Relay] Host опубликован! Сервер: " + relayBaseUrl + " | Комната: " + room, "green");
                    transport.awaitClosed();                    if (relayHostTransport == transport) { relayHostTransport = null; hostRelayRoom = null; }
                    if (!HOST_RUNNING.get()) return;
                    feedback("[Relay] Соединение потеряно. Переподключаю Host; LAN продолжает работать.", "red");
                    transport.close();                    Thread.sleep(5000);
                } catch (Exception e) {                    transport.close();
                    if (!HOST_RUNNING.get()) return;
                    feedback("[Relay] Не удалось подключиться к " + relayBaseUrl + ": " + e.getMessage() + ". Повтор через 10 секунд; LAN работает.", "red");
                    try { Thread.sleep(10000); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return; }
                }
            }
        }, "AFP-relay-host"); t.setDaemon(true); t.start();
    }

    private interface LineConnection extends AutoCloseable {
        String readLine() throws Exception;
        void writeLine(String line);
        default void publishPosition(String coordinates) { }
        default void setReadTimeout(int millis) { }
        @Override void close();
    }
    private static final class TcpLineConnection implements LineConnection {
        private final Socket socket; private final BufferedReader in; private final PrintWriter out;
        TcpLineConnection(Socket socket) throws IOException {
            this.socket = socket; socket.setSoTimeout(15000);
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
        }
        public String readLine() throws IOException { return in.readLine(); }
        public void writeLine(String line) { synchronized (out) { out.println(line); } }
        public void setReadTimeout(int millis) { try { socket.setSoTimeout(millis); } catch (IOException ignored) { } }
        public void close() { try { socket.close(); } catch (IOException ignored) { } }
    }
    private static final class RelayVirtualConnection implements LineConnection {
        private final RelayHostTransport owner; private final String clientId; private final BlockingQueue<String> incoming = new LinkedBlockingQueue<>();
        RelayVirtualConnection(RelayHostTransport owner, String clientId) { this.owner = owner; this.clientId = clientId; }
        void offer(String line) { incoming.offer(line); }
        public String readLine() throws Exception { String value = incoming.take(); return EOF.equals(value) ? null : value; }
        public void writeLine(String line) { owner.sendTo(clientId, line); }
        void authorize() { owner.authorize(clientId); }
        public void close() { incoming.offer(EOF); owner.remove(clientId); }
    }
    private static final class RelayHostTransport implements WebSocket.Listener, AutoCloseable {
        private volatile WebSocket ws; private volatile String failure; private final CountDownLatch ready = new CountDownLatch(1); private final CountDownLatch closed = new CountDownLatch(1);
        private final Map<String, RelayVirtualConnection> clients = new ConcurrentHashMap<>();
        private final Map<String, PublicKey> busPeerKeys = new ConcurrentHashMap<>();
        private final StringBuilder fragments = new StringBuilder();
        private volatile KeyPair busKeyPair;
        private volatile String busScope;
        private long lastBusScopeRefreshAt;
        void connect(URI uri) throws Exception {
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(75)).build().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(75)).buildAsync(uri, this).get(85, TimeUnit.SECONDS);
            if (!ready.await(20, TimeUnit.SECONDS)) throw new IOException("Relay не подтвердил создание комнаты");
            if (failure != null) throw new IOException(failure);
            busScope = relayServerScopeHash();
            if (busScope != null) {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("X25519");
                busKeyPair = generator.generateKeyPair();
                String publicKey = Base64.getEncoder().encodeToString(busKeyPair.getPublic().getEncoded());
                WebSocket socket = ws;
                if (socket != null && !socket.isOutputClosed())
                    socket.sendText("SCOPE|" + busScope + "|" + publicKey, true).get(5, TimeUnit.SECONDS);
            }
        }
        void refreshBusScope() {
            long now = System.currentTimeMillis();
            if (now - lastBusScopeRefreshAt < 2000L) return;
            lastBusScopeRefreshAt = now;
            String currentScope = relayServerScopeHash();
            if (Objects.equals(currentScope, busScope)) return;
            busPeerKeys.clear();
            WebSocket socket = ws;
            if (socket == null || socket.isOutputClosed()) return;
            try {
                if (currentScope == null) {
                    socket.sendText("SCOPE|CLEAR", true);
                    busScope = null;
                    busKeyPair = null;
                    return;
                }
                if (busKeyPair == null) busKeyPair = KeyPairGenerator.getInstance("X25519").generateKeyPair();
                String publicKey = Base64.getEncoder().encodeToString(busKeyPair.getPublic().getEncoded());
                socket.sendText("SCOPE|" + currentScope + "|" + publicKey, true);
                busScope = currentScope;
            } catch (Exception ignored) { }
        }

        public void onOpen(WebSocket webSocket) { ws = webSocket; webSocket.request(1); }
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            fragments.append(data);
            if (last) { String msg = fragments.toString(); fragments.setLength(0); handle(msg); }
            webSocket.request(1); return null;
        }
        private void handle(String msg) {
            if (msg.startsWith("READY|")) { ready.countDown(); return; }
            if (msg.equals("PING")) { WebSocket socket = ws; if (socket != null) socket.sendText("PONG", true); return; }
            if (msg.startsWith("KEY_IN|")) {
                String[] parts = msg.split("\\|", 3);
                if (parts.length == 3 && parts[1].matches("[A-Z0-9]{4,16}")) {
                    try {
                        byte[] encoded = Base64.getDecoder().decode(parts[2]);
                        if (encoded.length >= 32 && encoded.length <= 128)
                            busPeerKeys.put(parts[1], KeyFactory.getInstance("X25519")
                                    .generatePublic(new X509EncodedKeySpec(encoded)));
                    } catch (Exception ignored) { }
                }
                return;
            }
            if (msg.startsWith("KEY_OUT|")) {
                String room = msg.substring("KEY_OUT|".length());
                if (room.matches("[A-Z0-9]{4,16}")) busPeerKeys.remove(room);
                return;
            }
            if (msg.startsWith("BUS_IN|")) {
                String[] parts = msg.split("\\|", 4);
                if (parts.length == 4) {
                    String plaintext = decryptGlobalEvent(parts[1], parts[2], parts[3]);
                    if (plaintext != null) handleRelayGlobalEvent(parts[1], parts[2], plaintext);
                }
                return;
            }
            if (msg.startsWith("DISCOVER|")) {
                String requestId = msg.substring("DISCOVER|".length());
                Vec3d position = discoveryPosition;
                String world = discoveryWorldFingerprint;
                WebSocket socket = ws;
                if (HOST_RUNNING.get() && position != null && world != null && socket != null && !socket.isOutputClosed()) {
                    String payload = String.format(Locale.ROOT, "DISCOVER_POS|%s|%s|%.6f|%.6f|%.6f",
                            requestId, world, position.x, position.y, position.z);
                    socket.sendText(payload, true);
                }
                return;
            }
            if (msg.equals("PROX_RESET")) { relayProximity.clear(); return; }
            if (msg.equals("PROX_DONE")) { refreshDiscoverScreen(); return; }
            if (msg.startsWith("PROX|")) { String[] parts = msg.split("\\|", 4); if (parts.length >= 3) relayProximity.put(parts[1], parts[2]); return; }
            if (msg.startsWith("JOIN|")) {
                String id = msg.substring(5); RelayVirtualConnection c = new RelayVirtualConnection(this, id); clients.put(id, c);
                Thread t = new Thread(() -> {
                    try { handlePeer(new EncryptedLineConnection(c, localPassword)); }
                    catch (Exception e) { c.close(); }
                }, "AFP-relay-peer-" + id); t.setDaemon(true); t.start(); return;
            }
            if (msg.startsWith("C|")) {
                int split = msg.indexOf('|', 2); if (split > 0) {                    RelayVirtualConnection c = clients.get(msg.substring(2, split));
                    if (c != null) try { c.offer(new String(Base64.getDecoder().decode(msg.substring(split + 1)), StandardCharsets.UTF_8)); } catch (Exception ignored) { }
                }
                return;            }
            if (msg.startsWith("LEAVE|")) { remove(msg.substring(6)); }
        }
        Set<String> busPeerRooms() { return Set.copyOf(busPeerKeys.keySet()); }
        int busPeerCount() { return busPeerKeys.size(); }

        void publishGlobalEvent(String eventId, String plaintext) {
            for (String targetRoom : busPeerKeys.keySet()) publishGlobalEventToRoom(eventId, plaintext, targetRoom);
        }

        void publishGlobalEventToRoom(String eventId, String plaintext, String targetRoom) {
            WebSocket socket = ws;
            if (targetRoom == null || !targetRoom.matches("[A-Z0-9]{4,16}")) return;
            PublicKey recipient = busPeerKeys.get(targetRoom);
            if (socket == null || socket.isOutputClosed() || busKeyPair == null || busScope == null
                    || hostRelayRoom == null || recipient == null || eventId == null || !eventId.matches("[A-Za-z0-9_-]{8,64}")
                    || plaintext == null || plaintext.isBlank() || plaintext.length() > 2000) return;
            try {
                byte[] encrypted = encryptForRoom(eventId, targetRoom, recipient, plaintext);
                String encoded = Base64.getEncoder().encodeToString(encrypted);
                socket.sendText("BUS|" + eventId + "|" + targetRoom + "|" + encoded, true);
            } catch (Exception ignored) { }
        }

        private byte[] encryptForRoom(String eventId, String targetRoom, PublicKey recipientKey, String plaintext) throws Exception {
            KeyAgreement agreement = KeyAgreement.getInstance("X25519");
            agreement.init(busKeyPair.getPrivate());
            agreement.doPhase(recipientKey, true);
            byte[] shared = agreement.generateSecret();
            SecretKeySpec key = busAesKey(shared, hostRelayRoom, targetRoom);
            byte[] nonce = new byte[12]; RANDOM.nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(busAad(eventId, hostRelayRoom, targetRoom).getBytes(StandardCharsets.UTF_8));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] packed = new byte[nonce.length + encrypted.length];
            System.arraycopy(nonce, 0, packed, 0, nonce.length);
            System.arraycopy(encrypted, 0, packed, nonce.length, encrypted.length);
            return packed;
        }

        private String decryptGlobalEvent(String originRoom, String eventId, String encoded) {
            try {
                PublicKey senderKey = busPeerKeys.get(originRoom);
                if (senderKey == null || busKeyPair == null || busScope == null || hostRelayRoom == null) return null;
                byte[] packed = Base64.getDecoder().decode(encoded);
                if (packed.length < 28 || packed.length > 3000) return null;
                KeyAgreement agreement = KeyAgreement.getInstance("X25519");
                agreement.init(busKeyPair.getPrivate());
                agreement.doPhase(senderKey, true);
                byte[] shared = agreement.generateSecret();
                SecretKeySpec key = busAesKey(shared, originRoom, hostRelayRoom);
                byte[] nonce = Arrays.copyOfRange(packed, 0, 12);
                byte[] ciphertext = Arrays.copyOfRange(packed, 12, packed.length);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, nonce));
                cipher.updateAAD(busAad(eventId, originRoom, hostRelayRoom).getBytes(StandardCharsets.UTF_8));
                return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
            } catch (Exception ignored) { return null; }
        }

        private SecretKeySpec busAesKey(byte[] shared, String roomA, String roomB) throws Exception {
            String first = roomA.compareTo(roomB) <= 0 ? roomA : roomB;
            String second = roomA.compareTo(roomB) <= 0 ? roomB : roomA;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(shared);
            digest.update(("AFP-RELAY-BUS-V1|" + busScope + "|" + first + "|" + second)
                    .getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(digest.digest(), "AES");
        }

        private String busAad(String eventId, String originRoom, String targetRoom) {
            return "AFP-BUS-V1|" + busScope + "|" + originRoom + "|" + targetRoom + "|" + eventId;
        }
        void publishPosition(String coordinates) {
            WebSocket socket = ws;
            if (socket != null && !socket.isOutputClosed()) socket.sendText("POS|" + coordinates, true);
        }
        void authorize(String id) { WebSocket socket = ws; if (socket != null && !socket.isOutputClosed()) socket.sendText("AUTH|" + id, true); }
        void sendTo(String id, String line) {
            WebSocket socket = ws; if (socket != null && socket.isOutputClosed() == false)
                socket.sendText("H|" + id + "|" + Base64.getEncoder().encodeToString(line.getBytes(StandardCharsets.UTF_8)), true);
        }
        void remove(String id) { RelayVirtualConnection c = clients.remove(id); if (c != null) c.offer(EOF); }
        void awaitClosed() throws InterruptedException { closed.await(); }
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) { if (ready.getCount() > 0) failure = "Relay отклонил Host: " + reason; busPeerKeys.clear(); closed.countDown(); clients.values().forEach(c -> c.offer(EOF)); return null; }
        public void onError(WebSocket webSocket, Throwable error) { failure = "Ошибка WebSocket: " + error.getMessage(); busPeerKeys.clear(); ready.countDown(); closed.countDown(); clients.values().forEach(c -> c.offer(EOF)); }
        public void close() { WebSocket socket = ws; if (socket != null) socket.sendClose(WebSocket.NORMAL_CLOSURE, "host stopped"); closed.countDown(); clients.values().forEach(c -> c.offer(EOF)); }
    }
    private static final class RelayDiscoveryTransport implements WebSocket.Listener, AutoCloseable {
        private final String requestId;
        private final CountDownLatch ready = new CountDownLatch(1);
        private final CountDownLatch completed = new CountDownLatch(1);
        private final StringBuilder fragments = new StringBuilder();
        private volatile WebSocket ws;
        private volatile String failure;
        RelayDiscoveryTransport(String requestId) { this.requestId = requestId; }
        void connect(URI uri) throws Exception {
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
                    .newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10)).buildAsync(uri, this)
                    .get(12, TimeUnit.SECONDS);
            if (!ready.await(10, TimeUnit.SECONDS)) throw new IOException("Relay Discover handshake timeout");
            if (failure != null) throw new IOException(failure);
        }
        void request(String world, Vec3d position) throws Exception {
            WebSocket socket = ws;
            if (socket == null || socket.isOutputClosed()) throw new IOException("Relay Discover socket is closed");
            String payload = String.format(Locale.ROOT, "DISCOVER_REQ|%s|%s|%.6f|%.6f|%.6f",
                    requestId, world, position.x, position.y, position.z);
            socket.sendText(payload, true).get(5, TimeUnit.SECONDS);
        }
        boolean awaitResults(long timeout, TimeUnit unit) throws InterruptedException { return completed.await(timeout, unit); }
        public void onOpen(WebSocket webSocket) { ws = webSocket; webSocket.request(1); }
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            fragments.append(data);
            if (last) {
                String message = fragments.toString(); fragments.setLength(0);
                if (message.startsWith("READY|")) ready.countDown();
                else if (message.equals("PING")) webSocket.sendText("PONG", true);
                else if (message.startsWith("DISCOVER_RESULT|")) {
                    String[] fields = message.split("\\|", 5);
                    if (fields.length == 5 && requestId.equals(fields[1])) {
                        String room = fields[2], host = fields[3], bucket = fields[4];
                        if (bucket.equals("NEAR") || bucket.equals("MEDIUM") || bucket.equals("FAR")) {
                            relayProximity.put(room, bucket);
                            addDiscoverEntry(new DiscoverEntry(host, room, null, true, true, bucket));
                        }
                    }
                } else if (message.equals("DISCOVER_DONE|" + requestId)) completed.countDown();
            }
            webSocket.request(1); return null;
        }
        public void onError(WebSocket webSocket, Throwable error) {
            failure = error.getMessage(); ready.countDown(); completed.countDown();
        }
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            completed.countDown(); return null;
        }
        public void close() {
            WebSocket socket = ws;
            if (socket != null && !socket.isOutputClosed()) socket.sendClose(WebSocket.NORMAL_CLOSURE, "discover complete");
        }
    }

    private static final class RelayClientTransport implements LineConnection, WebSocket.Listener {
        private volatile WebSocket ws; private volatile String failure; private volatile boolean authenticated;
        private final BlockingQueue<String> incoming = new LinkedBlockingQueue<>(); private final CountDownLatch ready = new CountDownLatch(1); private final StringBuilder fragments = new StringBuilder();
        void connect(URI uri) throws Exception {
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(75)).build().newWebSocketBuilder().connectTimeout(Duration.ofSeconds(75)).buildAsync(uri, this).get(85, TimeUnit.SECONDS);
            if (!ready.await(20, TimeUnit.SECONDS)) throw new IOException("Комната не найдена на указанном Relay-сервере");
            if (failure != null) throw new IOException(failure);
        }
        public void onOpen(WebSocket webSocket) { ws = webSocket; webSocket.request(1); }
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            fragments.append(data);
            if (last) {
                String msg = fragments.toString(); fragments.setLength(0);
                if (msg.startsWith("READY|")) ready.countDown();
                else if (msg.equals("PING")) { WebSocket socket = ws; if (socket != null) socket.sendText("PONG", true); }
                else if (msg.equals("PROX_RESET")) relayProximity.clear();
                else if (msg.equals("PROX_DONE")) refreshDiscoverScreen();
                else if (msg.startsWith("PROX|")) { String[] parts = msg.split("\\|", 4); if (parts.length >= 3) relayProximity.put(parts[1], parts[2]); }
                else if (msg.startsWith("DATA|")) try { incoming.offer(new String(Base64.getDecoder().decode(msg.substring(5)), StandardCharsets.UTF_8)); } catch (Exception ignored) { }
                else if (msg.equals("STATUS|WAITING")) {
                    if (authenticated) { authenticated = false; incoming.offer("REAUTH"); }
                    feedback("[Relay] Host отключён. Ожидаю его возвращения.", "yellow");
                }
                else if (msg.equals("CLOSED")) incoming.offer("CLOSED");
                else if (msg.startsWith("STATUS|")) feedback("[Relay] " + (msg.endsWith("WAITING") ? "Host отключён. Ожидаю его возвращения; переподключение будет автоматическим." : "Host снова в сети. Восстанавливаю сессию."), "aqua");
            }
            webSocket.request(1); return null;
        }
        public String readLine() throws Exception { String value = incoming.take(); return EOF.equals(value) ? null : value; }
        void setAuthenticated(boolean value) { authenticated = value; }
        public void publishPosition(String coordinates) { WebSocket socket = ws; if (socket != null && !socket.isOutputClosed()) socket.sendText("POS|" + coordinates, true); }
        public void writeLine(String line) { WebSocket socket = ws; if (socket != null && !socket.isOutputClosed()) socket.sendText("DATA|" + Base64.getEncoder().encodeToString(line.getBytes(StandardCharsets.UTF_8)), true); }
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) { if (ready.getCount() > 0) failure = "Комната не найдена или отклонено подключение: " + reason; incoming.offer(EOF); ready.countDown(); return null; }
        public void onError(WebSocket webSocket, Throwable error) { failure = "Ошибка WebSocket: " + error.getMessage(); incoming.offer(EOF); ready.countDown(); }
        public void close() { WebSocket socket = ws; if (socket != null) socket.sendClose(WebSocket.NORMAL_CLOSURE, "client disconnected"); incoming.offer(EOF); }
    }

    private static Path homeCooldownCacheFile() { return FabricLoader.getInstance().getConfigDir().resolve("autofarexpull-home-cooldowns.properties"); }

    private static synchronized void loadHomeCooldownCache() {
        Path file = homeCooldownCacheFile();
        if (!Files.exists(file)) return;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Properties p = new Properties(); p.load(reader);
            long now = System.currentTimeMillis();
            for (String key : p.stringPropertyNames()) {
                if (!key.matches("server\\.[a-f0-9]{64}\\.until")) continue;
                long until = Long.parseLong(p.getProperty(key, "0"));
                if (until > now && until - now <= 86_400_000L) HOME_COOLDOWN_UNTIL.put(key.substring(7, 71), until);
            }
        } catch (Exception e) { System.out.println(TAG + "Could not load /home cooldown cache: " + e.getMessage()); }
    }

    private static synchronized void saveHomeCooldownCache() {
        try {
            Properties p = new Properties(); long now = System.currentTimeMillis();
            HOME_COOLDOWN_UNTIL.entrySet().removeIf(entry -> entry.getValue() <= now);
            for (Map.Entry<String, Long> entry : HOME_COOLDOWN_UNTIL.entrySet())
                if (entry.getKey().matches("[a-f0-9]{64}") && entry.getValue() - now <= 86_400_000L)
                    p.setProperty("server." + entry.getKey() + ".until", Long.toString(entry.getValue()));
            Path file = homeCooldownCacheFile(); Files.createDirectories(file.getParent());
            try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) { p.store(writer, "AutoFarexPull per-server /home cooldowns"); }
        } catch (Exception e) { System.out.println(TAG + "Could not save /home cooldown cache: " + e.getMessage()); }
    }

    private static boolean mergeHomeCooldown(String hash, long until) {
        long now = System.currentTimeMillis();
        if (hash == null || !hash.matches("[a-f0-9]{64}") || until <= now || until - now > 86_401_000L) return false;
        long previous = HOME_COOLDOWN_UNTIL.getOrDefault(hash, 0L);
        if (until <= previous) return false;
        HOME_COOLDOWN_UNTIL.put(hash, until);
        saveHomeCooldownCache();
        return true;
    }

    private static void applySharedHomeCooldown(String frame) {
        if (!homeCooldownSharingEnabled) return;
        String[] parts = frame.split("\\|", 3);
        if (parts.length != 3) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.world == null) return;
        try {
            String hash = parts[1];
            long until = Long.parseLong(parts[2]);
            if (!hash.equals(pearlServerFingerprint(mc))) return;
            mergeHomeCooldown(hash, until);
        } catch (NumberFormatException ignored) { }
    }

    private static void publishSharedHomeCooldown(String serverHash, long until) {
        if (!homeCooldownSharingEnabled) return;
        RelayHostTransport relay = relayHostTransport;
        String scopeHash = relayServerScopeHash();
        if (relay == null || hostRelayRoom == null || serverHash == null
                || !serverHash.matches("[a-f0-9]{64}") || scopeHash == null
                || !scopeHash.matches("[a-f0-9]{64}")) return;
        // The Relay routing scope and the application's salted per-server cache key
        // are intentionally separate hashes and must never be compared as if identical.
        String payload = "AFP_HOME_COOLDOWN_V2|" + System.currentTimeMillis()
                + "|" + scopeHash + "|" + serverHash + "|" + until;
        relay.publishGlobalEvent(UUID.randomUUID().toString().replace("-", ""), payload);
    }

        // AutoBot Host library: recordings are independent from HUB routes and session settings.
    private static Path autoBotFile() { return FabricLoader.getInstance().getConfigDir().resolve("autofarexpull-autobot.properties"); }

    private static synchronized void loadAutoBotData() {
        AUTOBOT_SKILLS.clear(); AUTOBOT_SUBSCRIPTIONS.clear(); AUTOBOT_BIND_CODES.clear(); AUTOBOT_BIND_MODIFIERS.clear(); AUTOBOT_BIND_KEY_SEQUENCES.clear();
        AUTOBOT_ITEM_TRIGGERS.clear(); autobotItemActivationEnabled = false;
        CLIENT_HOST_SUBSCRIPTIONS.clear();
        Path file = autoBotFile(); if (!Files.isRegularFile(file)) return;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Properties p = new Properties(); p.load(reader);
            autobotItemActivationEnabled = Boolean.parseBoolean(p.getProperty("itemActivation.enabled", "false"));
            int triggerCount = Math.max(0, Math.min(100, Integer.parseInt(p.getProperty("itemTriggers.count", "0"))));
            for (int i = 0; i < triggerCount; i++) {
                String prefix = "itemTrigger." + i + ".";
                String itemId = p.getProperty(prefix + "item", "minecraft:fishing_rod");
                String skillId = p.getProperty(prefix + "skill", "");
                if (!itemId.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || !skillId.matches("[a-f0-9]{32}")) continue;
                int conditionCount = Math.max(0, Math.min(32, Integer.parseInt(p.getProperty(prefix + "conditions.count", "0"))));
                List<AutoBotItemCondition> conditions = new ArrayList<>();
                for (int j = 0; j < conditionCount; j++) {
                    String conditionPrefix = prefix + "condition." + j + ".";
                    String type = p.getProperty(conditionPrefix + "type", "");
                    String value = p.getProperty(conditionPrefix + "value", "");
                    if (Set.of("name", "description", "enchantment").contains(type) && !value.isBlank() && value.length() <= 256)
                        conditions.add(new AutoBotItemCondition(type, value));
                }
                AUTOBOT_ITEM_TRIGGERS.add(new AutoBotItemTrigger(itemId, skillId, List.copyOf(conditions)));
            }
            int count = Math.max(0, Math.min(100, Integer.parseInt(p.getProperty("skills.count", "0"))));
            for (int i = 0; i < count; i++) {
                String prefix = "skill." + i + ".", id = p.getProperty(prefix + "id", ""), name = p.getProperty(prefix + "name", "");
                if (!id.matches("[a-f0-9]{32}") || name.isBlank() || name.length() > 48) continue;
                int n = Math.max(0, Math.min(60000, Integer.parseInt(p.getProperty(prefix + "actions.count", "0"))));
                List<HubAction> actions = new ArrayList<>();
                for (int j = 0; j < n; j++) { HubAction a = decodeHubAction(p.getProperty(prefix + "action." + j, "")); if (isValidAutoBotAction(a)) actions.add(a); }
                if (!actions.isEmpty()) AUTOBOT_SKILLS.put(id, new AutoBotSkill(id, name, Long.parseLong(p.getProperty(prefix + "createdAt", "0")), List.copyOf(actions)));
            }
            int subs = Math.max(0, Math.min(100, Integer.parseInt(p.getProperty("subscriptions.count", "0"))));
            for (int i = 0; i < subs; i++) { String id = p.getProperty("subscription." + i, ""); if (id.matches("[a-f0-9]{32}")) AUTOBOT_SUBSCRIPTIONS.add(id); }
            int hostSubscriptions = Math.max(0, Math.min(500, Integer.parseInt(p.getProperty("hostSubscriptions.count", "0"))));
            for (int i = 0; i < hostSubscriptions; i++) {
                String prefix = "hostSubscriptions." + i + ".";
                String sessionId = hubDecode(p.getProperty(prefix + "session", ""));
                if (sessionId.isBlank() || sessionId.length() > 512) continue;
                int n = Math.max(0, Math.min(100, Integer.parseInt(p.getProperty(prefix + "skills.count", "0"))));
                Set<String> ids = ConcurrentHashMap.newKeySet();
                for (int j = 0; j < n; j++) {
                    String id = p.getProperty(prefix + "skill." + j, "");
                    if (id.matches("[a-f0-9]{32}")) ids.add(id);
                }
                CLIENT_HOST_SUBSCRIPTIONS.put(sessionId, ids);
            }
            int bindings = Math.max(0, Math.min(100, Integer.parseInt(p.getProperty("bindings.count", "0"))));
            for (int i = 0; i < bindings; i++) {
                String prefix = "binding." + i + ".";
                String id = p.getProperty(prefix + "id", "");
                Set<Integer> keys = new HashSet<>();
                String encodedKeys = p.getProperty(prefix + "keys", "");
                if (!encodedKeys.isBlank()) {
                    for (String part : encodedKeys.split(",")) { try { int key = Integer.parseInt(part); if (key >= 32 && key <= 348) keys.add(key); } catch (NumberFormatException ignored) { } }
                } else {
                    int key = Integer.parseInt(p.getProperty(prefix + "key", "-1"));
                    int modifiers = Integer.parseInt(p.getProperty(prefix + "modifiers", "0"));
                    if (key >= 32 && key <= 348) keys.add(key);
                    if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0) keys.add(GLFW.GLFW_KEY_LEFT_CONTROL);
                    if ((modifiers & GLFW.GLFW_MOD_ALT) != 0) keys.add(GLFW.GLFW_KEY_LEFT_ALT);
                    if ((modifiers & GLFW.GLFW_MOD_SHIFT) != 0) keys.add(GLFW.GLFW_KEY_LEFT_SHIFT);
                    if ((modifiers & GLFW.GLFW_MOD_SUPER) != 0) keys.add(GLFW.GLFW_KEY_LEFT_SUPER);
                }
                if (id.matches("[a-f0-9]{32}") && !keys.isEmpty()) AUTOBOT_BIND_KEY_SEQUENCES.put(id, Set.copyOf(keys));
            }
        } catch (Exception e) { AUTOBOT_SKILLS.clear(); System.out.println(TAG + "Could not load AutoBot library: " + e.getMessage()); }
    }

    private static synchronized void saveAutoBotData() {
        try {
            Properties p = new Properties(); List<AutoBotSkill> skills;
            synchronized (AUTOBOT_SKILLS) { skills = AUTOBOT_SKILLS.values().stream().limit(100).toList(); }
            p.setProperty("itemActivation.enabled", Boolean.toString(autobotItemActivationEnabled));
            List<AutoBotItemTrigger> itemTriggers;
            synchronized (AUTOBOT_ITEM_TRIGGERS) { itemTriggers = AUTOBOT_ITEM_TRIGGERS.stream().limit(100).toList(); }
            p.setProperty("itemTriggers.count", Integer.toString(itemTriggers.size()));
            for (int i = 0; i < itemTriggers.size(); i++) {
                AutoBotItemTrigger trigger = itemTriggers.get(i);
                String prefix = "itemTrigger." + i + ".";
                p.setProperty(prefix + "item", trigger.itemId());
                p.setProperty(prefix + "skill", trigger.skillId());
                int n = Math.min(32, trigger.conditions().size());
                p.setProperty(prefix + "conditions.count", Integer.toString(n));
                for (int j = 0; j < n; j++) {
                    AutoBotItemCondition condition = trigger.conditions().get(j);
                    p.setProperty(prefix + "condition." + j + ".type", condition.type());
                    p.setProperty(prefix + "condition." + j + ".value", condition.value());
                }
            }
            p.setProperty("skills.count", Integer.toString(skills.size()));
            for (int i = 0; i < skills.size(); i++) {
                AutoBotSkill skill = skills.get(i); String prefix = "skill." + i + ".";
                p.setProperty(prefix + "id", skill.id()); p.setProperty(prefix + "name", skill.name()); p.setProperty(prefix + "createdAt", Long.toString(skill.createdAt()));
                int n = Math.min(60000, skill.actions().size()); p.setProperty(prefix + "actions.count", Integer.toString(n));
                for (int j = 0; j < n; j++) p.setProperty(prefix + "action." + j, encodeHubAction(skill.actions().get(j)));
            }
            ClientHostSession activeSession = activeClientSessionId == null ? null : CLIENT_HOST_SESSIONS.get(activeClientSessionId);
            if (activeSession != null) { activeSession.subscriptions.clear(); activeSession.subscriptions.addAll(AUTOBOT_SUBSCRIPTIONS); }
            for (ClientHostSession session : CLIENT_HOST_SESSIONS.values())
                CLIENT_HOST_SUBSCRIPTIONS.put(session.id, new HashSet<>(session.subscriptions));
            List<String> subs = AUTOBOT_SUBSCRIPTIONS.stream().filter(id -> id.matches("[a-f0-9]{32}")).limit(100).toList();
            p.setProperty("subscriptions.count", Integer.toString(subs.size()));
            for (int i = 0; i < subs.size(); i++) p.setProperty("subscription." + i, subs.get(i));
            List<Map.Entry<String, Set<String>>> hostSubs = CLIENT_HOST_SUBSCRIPTIONS.entrySet().stream().limit(500).toList();
            p.setProperty("hostSubscriptions.count", Integer.toString(hostSubs.size()));
            for (int i = 0; i < hostSubs.size(); i++) {
                String prefix = "hostSubscriptions." + i + ".";
                p.setProperty(prefix + "session", hubEncode(hostSubs.get(i).getKey()));
                List<String> ids = hostSubs.get(i).getValue().stream().filter(id -> id.matches("[a-f0-9]{32}")).limit(100).toList();
                p.setProperty(prefix + "skills.count", Integer.toString(ids.size()));
                for (int j = 0; j < ids.size(); j++) p.setProperty(prefix + "skill." + j, ids.get(j));
            }
            List<String> bound = AUTOBOT_BIND_KEY_SEQUENCES.keySet().stream().limit(100).toList();
            p.setProperty("bindings.count", Integer.toString(bound.size()));
            for (int i = 0; i < bound.size(); i++) {
                String id = bound.get(i);
                String encodedKeys = AUTOBOT_BIND_KEY_SEQUENCES.get(id).stream().sorted().map(String::valueOf).reduce((a, b) -> a + "," + b).orElse("");
                p.setProperty("binding." + i + ".id", id);
                p.setProperty("binding." + i + ".keys", encodedKeys);
            }
            Path file = autoBotFile(); Files.createDirectories(file.getParent()); Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) { p.store(writer, "AutoFarexPull AutoBot skills and subscriptions"); }
            try { Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE); }
            catch (IOException ignored) { Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        } catch (Exception e) { feedback("Не удалось сохранить AutoBot: " + e.getMessage(), "red"); }
    }

    private static boolean isValidAutoBotAction(HubAction a) {
        return a != null && a.durationTicks >= 0 && a.durationTicks <= 12000
                && Float.isFinite(a.yaw) && Math.abs(a.yaw) <= 3600 && Float.isFinite(a.pitch) && Math.abs(a.pitch) <= 180
                && a.selectedSlot >= -1 && a.selectedSlot <= 8 && a.menuSlot >= -5 && a.menuSlot <= 10000
                && (a.menuSlot != -5 || (a.blockX >= -30000000 && a.blockX <= 30000000 && a.blockY >= -4096 && a.blockY <= 4096
                    && a.blockZ >= -30000000 && a.blockZ <= 30000000 && Set.of("DOWN","UP","NORTH","SOUTH","WEST","EAST").contains(a.blockSide)
                    && Double.isFinite(a.hitX) && Double.isFinite(a.hitY) && Double.isFinite(a.hitZ)
                    && a.blockDimension != null && a.blockDimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") && (a.blockHand == 0 || a.blockHand == 1)))
                && a.menuButton >= 0 && a.menuButton <= 1
                && (a.heldItemId == null || a.heldItemId.length() <= 128) && (a.menuTitle == null || a.menuTitle.length() <= 256)
                && (a.menuItemId == null || a.menuItemId.length() <= 128) && (a.menuItemName == null || a.menuItemName.length() <= 256);
    }

    private static boolean beginAutoBotRecording(MinecraftClient mc, ServerInfo server) {
        if (!HOST_RUNNING.get()) { feedback("Записывать навыки AutoBot может только Host.", "red"); return false; }
        if (mc == null || mc.player == null || mc.world == null || server == null || server.address == null) { feedback("Для записи AutoBot нужно находиться на сервере.", "red"); return false; }
        if (hostAnchor == null || hostAnchorDimension == null) { feedback("Нельзя начать запись AutoBot: сначала зафиксируй проверенную точку Host Anchor.", "red"); return false; }
        if (autobotRecording || autobotPlaybackActive || autobotReturning || hubRecording || hubReplayActive || hubRecoveryTriggered || healingTask != null || doctorPreparation != null
                || rescueNavigation != null || homeRecoveryActive || returningToAnchor || forcedAnchorReturnPending || rescueInteractionActive || !RESCUE_QUEUE.isEmpty()) {
            feedback("Нельзя начать запись: Farex уже выполняет другую задачу.", "yellow"); return false;
        }
        autobotRecordingActions.clear(); autobotLastScreenTitle = null; autobotRecordingServer = server.address.trim().toLowerCase(Locale.ROOT); autobotRecording = true;
        spySneakForced = false; mc.options.sneakKey.setPressed(false);
        feedback("AutoBot: запись началась. Выполняй последовательность; для сохранения: /afp autobot stop <название>.", "aqua"); return true;
    }

    public static void recordAutoBotBlockInteraction(BlockPos pos, Direction side, Vec3d hitPos, int hand) {
        if (!HOST_RUNNING.get() || !autobotRecording || pos == null || side == null || hitPos == null || (hand != 0 && hand != 1)) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.player == null || mc.world == null || autobotRecordingActions.size() >= 60000) return;
        ClientPlayerEntity player = mc.player;
        autobotRecordingActions.add(HubAction.blockInteraction(player.getYaw(), player.getPitch(),
                player.getInventory().getSelectedSlot(), itemId(hand == 1 ? player.getOffHandStack() : player.getMainHandStack()),
                pos, side, hitPos, mc.world.getRegistryKey().getValue().toString(), hand));
        autobotLastBlockInteractionTick = mc.world.getTime();
    }


    public static void onAutoBotItemUsed(ClientPlayerEntity player, Hand hand, ActionResult result) {
        if (result == null || !result.isAccepted() || player == null || !autobotItemActivationEnabled
                || HOST_RUNNING.get() || !clientSessionAuthenticated || clientConnection == null) return;
        long now = System.currentTimeMillis();
        if (now - lastAutoBotItemTriggerAt < 500L) return;
        ItemStack stack = player.getStackInHand(hand);
        if (stack == null || stack.isEmpty()) return;
        String itemId = Registries.ITEM.getId(stack.getItem()).toString();
        List<AutoBotItemTrigger> triggers;
        synchronized (AUTOBOT_ITEM_TRIGGERS) { triggers = List.copyOf(AUTOBOT_ITEM_TRIGGERS); }
        for (AutoBotItemTrigger trigger : triggers) {
            if (!itemId.equals(trigger.itemId()) || !AUTOBOT_SUBSCRIPTIONS.contains(trigger.skillId())
                    || !AUTOBOT_REMOTE_CATALOG.containsKey(trigger.skillId())) continue;
            boolean matches = true;
            for (AutoBotItemCondition condition : trigger.conditions()) {
                String actual = switch (condition.type()) {
                    case "name" -> {
                        Text customName = stack.get(DataComponentTypes.CUSTOM_NAME);
                        yield customName == null ? "" : customName.getString();
                    }
                    case "description" -> {
                        var lore = stack.get(DataComponentTypes.LORE);
                        yield lore == null ? "" : lore.lines().stream().map(Text::getString).reduce((a, b) -> a + "\n" + b).orElse("");
                    }
                    case "enchantment" -> String.valueOf(stack.get(DataComponentTypes.ENCHANTMENTS)) + " "
                            + String.valueOf(stack.get(DataComponentTypes.STORED_ENCHANTMENTS));
                    default -> "";
                };
                boolean conditionMatches = condition.type().equals("name")
                        ? actual.equalsIgnoreCase(condition.value())
                        : actual.toLowerCase(Locale.ROOT).contains(condition.value().toLowerCase(Locale.ROOT));
                if (actual.isBlank() || !conditionMatches) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                lastAutoBotItemTriggerAt = now;
                sendClient("AUTOBOT_RUN|" + trigger.skillId());
                break;
            }
        }
    }

    private static void recordAutoBotCommand(String command) {
        if (!autobotRecording || command == null || command.isBlank() || command.length() > 256) return;
        String normalized = command.trim();
        if (normalized.startsWith("afp ") || normalized.equals("afp")) return;
        String root = normalized.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
        // Record navigation commands used to reach a home/warp, but never auth or password commands.
        if (!Set.of("home", "homes", "warp", "spawn", "island", "is").contains(root)) return;
        if (autobotRecordingActions.size() >= 60000) return;
        autobotRecordingActions.add(new HubAction(0, 0, 0, -1, "", false, false, false, false, false, false,
                false, false, false, normalized, -4, "", "", 0));
    }

    private static void recordAutoBotFrame(MinecraftClient mc) {
        if (!autobotRecording || mc == null || mc.player == null || mc.world == null || autobotRecordingActions.size() >= 60000) return;
        ClientPlayerEntity p = mc.player;
        if (mc.currentScreen instanceof HandledScreen<?> menu) {
            String title = menu.getTitle().getString();
            if (!Objects.equals(autobotLastScreenTitle, title)) {
                if (autobotLastScreenTitle != null) autobotRecordingActions.add(new HubAction(0,p.getYaw(),p.getPitch(),p.getInventory().getSelectedSlot(),itemId(p.getMainHandStack()),
                        false,false,false,false,false,false,false,false,false,autobotLastScreenTitle,-3,"","",0));
                autobotRecordingActions.add(new HubAction(0,p.getYaw(),p.getPitch(),p.getInventory().getSelectedSlot(),itemId(p.getMainHandStack()),
                        false,false,false,false,false,false,false,false,false,title,-2,"","",0));
                autobotLastScreenTitle = title;
            }
            return;
        }
        if (autobotLastScreenTitle != null) {
            autobotRecordingActions.add(new HubAction(0,p.getYaw(),p.getPitch(),p.getInventory().getSelectedSlot(),itemId(p.getMainHandStack()),
                    false,false,false,false,false,false,false,false,false,autobotLastScreenTitle,-3,"","",0));
            autobotLastScreenTitle = null;
        }
        HubAction a = new HubAction(1,p.getYaw(),p.getPitch(),p.getInventory().getSelectedSlot(),itemId(p.getMainHandStack()),
                mc.options.forwardKey.isPressed(),mc.options.backKey.isPressed(),mc.options.leftKey.isPressed(),mc.options.rightKey.isPressed(),
                mc.options.jumpKey.isPressed(),mc.options.sneakKey.isPressed(),mc.options.sprintKey.isPressed(),mc.options.useKey.isPressed() && autobotLastBlockInteractionTick != mc.world.getTime(),
                mc.options.attackKey.isPressed(),"",-1,"","",0);
        if (!autobotRecordingActions.isEmpty()) {
            int i=autobotRecordingActions.size()-1; HubAction last=autobotRecordingActions.get(i);
            if(last.sameInput(a)&&last.durationTicks<12000){autobotRecordingActions.set(i,last.withDuration(last.durationTicks+1));return;}
        }
        autobotRecordingActions.add(a);
    }

    private static void recordAutoBotMenuClick(Screen screen,double x,double y,int button) {
        if(!autobotRecording||!(screen instanceof HandledScreen<?> menu)||autobotRecordingActions.size()>=60000||button<0||button>1)return;
        try {
            net.minecraft.screen.slot.Slot slot=((HandledScreenAccessor)menu).autofarexpull$invokeGetSlotAt(x,y);
            if(slot==null)return; ItemStack stack=slot.getStack();
            autobotRecordingActions.add(new HubAction(0,0,0,-1,"",false,false,false,false,false,false,false,false,false,
                    menu.getTitle().getString(),slot.id,itemId(stack),stack.isEmpty()?"":stack.getName().getString(),Math.max(0,Math.min(1,button))));
        } catch(RuntimeException ignored) { }
    }

    private static boolean finishAutoBotRecording(String rawName) {
        if(!HOST_RUNNING.get()||!autobotRecording){feedback("Сейчас нет активной записи AutoBot.","yellow");return false;}
        String name=rawName==null?"":rawName.trim().replace('|',' ').replace('\n',' ').replace('\r',' ');
        if(name.isBlank()||name.length()>48){feedback("Название навыка должно содержать от 1 до 48 символов.","red");return false;}
        if(autobotRecordingActions.isEmpty()){cancelAutoBotRecording("не записано ни одного действия");return false;}
        List<HubAction> actions=List.copyOf(autobotRecordingActions);
        if(actions.size()>60000||actions.stream().anyMatch(a->!isValidAutoBotAction(a))){cancelAutoBotRecording("некорректные данные записи");return false;}
        String id=UUID.randomUUID().toString().replace("-","");
        synchronized(AUTOBOT_SKILLS){if(AUTOBOT_SKILLS.size()>=100){feedback("Библиотека заполнена (максимум 100 навыков).","red");return false;}
            AUTOBOT_SKILLS.put(id,new AutoBotSkill(id,name,System.currentTimeMillis(),actions));}
        autobotRecording=false;autobotRecordingServer=null;autobotLastScreenTitle=null;autobotRecordingActions.clear();saveAutoBotData();broadcastAutoBotCatalog();
        feedback("Навык «"+name+"» сохранён. Действий: "+actions.size()+". ID: "+id,"green");
        beginAutoBotAnchorReturn(MinecraftClient.getInstance(), "AutoBot: запись сохранена. Возвращаю Farex на точку Host Anchor; MODEL BUSY сохранён.");
        MinecraftClient screenClient = MinecraftClient.getInstance();
        if (screenClient != null && screenClient.currentScreen instanceof AutoBotScreen screen) screen.refreshScreen();
        return true;
    }

    private static void cancelAutoBotRecording(String reason) {
        autobotRecording=false;autobotRecordingServer=null;autobotLastScreenTitle=null;autobotRecordingActions.clear();releaseHubReplayKeys(MinecraftClient.getInstance());
        feedback("Запись AutoBot отменена: "+reason+".","yellow");
    }

    private static void showAutoBotStatus() {
        if(HOST_RUNNING.get()){feedback("AutoBot HOST: /afp autobot record; /afp autobot stop <название>; /afp autobot list; /afp autobot delete <ID>.","aqua");listAutoBotSkills();}
        else if(clientSessionAuthenticated&&clientConnection!=null){feedback("AutoBot CLIENT: /afp autobot catalog; subscribe <ID>; unsubscribe <ID>.","aqua");sendClient("AUTOBOT_CATALOG_GET");}
        else feedback("AutoBot недоступен: запусти Host или подключись к Host.","yellow");
    }

    private static void listAutoBotSkills() {
        if(HOST_RUNNING.get()){synchronized(AUTOBOT_SKILLS){feedback("Библиотека Host: "+AUTOBOT_SKILLS.size()+" навыков.","aqua");
            for(AutoBotSkill s:AUTOBOT_SKILLS.values())feedback(s.name()+" — "+s.id()+" ("+s.actions().size()+" действий)","gray");}}
        else {feedback("Каталог Host: "+AUTOBOT_REMOTE_CATALOG.size()+" навыков; подписок: "+AUTOBOT_SUBSCRIPTIONS.size(),"aqua");
            AUTOBOT_REMOTE_CATALOG.values().stream().sorted(Comparator.comparing(AutoBotCatalogEntry::name))
                    .forEach(s->feedback((AUTOBOT_SUBSCRIPTIONS.contains(s.id())?"[✓] ":"[ ] ")+s.name()+" — "+s.id(),"gray"));}
    }

    private static boolean deleteAutoBotSkill(String id) {
        if(!HOST_RUNNING.get()){feedback("Удалять навыки может только Host.","red");return false;}
        if(id==null||!id.matches("[a-f0-9]{32}")){feedback("Некорректный ID навыка.","red");return false;}
        AutoBotSkill removed; synchronized(AUTOBOT_SKILLS){removed=AUTOBOT_SKILLS.remove(id);}
        if(removed==null){feedback("Навык не найден.","yellow");return false;}
        saveAutoBotData();broadcastAutoBotCatalog();feedback("Навык «"+removed.name()+"» удалён.","green");return true;
    }

    private static int setAutoBotSubscription(String id,boolean subscribe) {
        if(HOST_RUNNING.get()||!clientSessionAuthenticated||clientConnection==null){feedback("Подписки доступны только подключённому Client.","red");return 0;}
        if(id==null||!id.matches("[a-f0-9]{32}")){feedback("Некорректный ID навыка.","red");return 0;}
        if(subscribe&&!AUTOBOT_REMOTE_CATALOG.containsKey(id)){feedback("Навык отсутствует в каталоге. Выполни /afp autobot catalog.","yellow");return 0;}
        sendClient((subscribe?"AUTOBOT_SUBSCRIBE|":"AUTOBOT_UNSUBSCRIBE|")+id);
        feedback(subscribe ? "Запрос на подписку отправлен Host..." : "Запрос на отмену подписки отправлен Host...", "aqua");
        return 1;
    }

    private static void sendAutoBotCatalog(LineConnection connection) {
        if(connection==null)return; List<AutoBotSkill> skills;
        synchronized(AUTOBOT_SKILLS){skills=new ArrayList<>(AUTOBOT_SKILLS.values());}
        try {connection.writeLine("AUTOBOT_CATALOG_BEGIN|"+skills.size());
            for(AutoBotSkill s:skills){String n=Base64.getUrlEncoder().withoutPadding().encodeToString(s.name().getBytes(StandardCharsets.UTF_8));
                connection.writeLine("AUTOBOT_SKILL|"+s.id()+"|"+n);}
            connection.writeLine("AUTOBOT_CATALOG_END");
        } catch(Exception e){System.out.println(TAG+"Could not send AutoBot catalog: "+e.getMessage());}
    }
    private static void broadcastAutoBotCatalog(){
        Set<String> validIds;
        synchronized (AUTOBOT_SKILLS) { validIds = new HashSet<>(AUTOBOT_SKILLS.keySet()); }
        for (ClientPeer peer : PEERS.values()) {
            peer.autoBotSubscriptions.retainAll(validIds);
            sendAutoBotCatalog(peer.connection);
        }
    }




    private static Set<Integer> readAutoBotPressedKeys(long window) {
        Set<Integer> pressed = new HashSet<>();
        for (int key = 32; key <= 348; key++) {
            if (GLFW.glfwGetKey(window, key) == GLFW.GLFW_PRESS) pressed.add(key);
        }
        return pressed;
    }

    private static String formatAutoBotKeySequence(Set<Integer> keys) {
        if (keys == null || keys.isEmpty()) return "Нет бинда";
        return keys.stream().sorted().map(key -> InputUtil.Type.KEYSYM.createFromCode(key).getLocalizedText().getString())
                .reduce((a, b) -> a + " + " + b).orElse("Нет бинда");
    }

    private static boolean isAutoBotModifierKey(int key) {
        return key == GLFW.GLFW_KEY_LEFT_SHIFT || key == GLFW.GLFW_KEY_RIGHT_SHIFT
                || key == GLFW.GLFW_KEY_LEFT_CONTROL || key == GLFW.GLFW_KEY_RIGHT_CONTROL
                || key == GLFW.GLFW_KEY_LEFT_ALT || key == GLFW.GLFW_KEY_RIGHT_ALT
                || key == GLFW.GLFW_KEY_LEFT_SUPER || key == GLFW.GLFW_KEY_RIGHT_SUPER;
    }

    private static int readAutoBotModifierMask(long window) {
        int mask = 0;
        if (GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS) mask |= GLFW.GLFW_MOD_SHIFT;
        if (GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_CONTROL) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_CONTROL) == GLFW.GLFW_PRESS) mask |= GLFW.GLFW_MOD_CONTROL;
        if (GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_ALT) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_ALT) == GLFW.GLFW_PRESS) mask |= GLFW.GLFW_MOD_ALT;
        if (GLFW.glfwGetKey(window, GLFW.GLFW_KEY_LEFT_SUPER) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(window, GLFW.GLFW_KEY_RIGHT_SUPER) == GLFW.GLFW_PRESS) mask |= GLFW.GLFW_MOD_SUPER;
        return mask;
    }

    private static String formatAutoBotBinding(int keyCode, int modifiers) {
        if (keyCode < 0) return "Нет бинда";
        List<String> parts = new ArrayList<>();
        if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0) parts.add("CTRL");
        if ((modifiers & GLFW.GLFW_MOD_ALT) != 0) parts.add("ALT");
        if ((modifiers & GLFW.GLFW_MOD_SHIFT) != 0) parts.add("SHIFT");
        if ((modifiers & GLFW.GLFW_MOD_SUPER) != 0) parts.add("WIN");
        parts.add(InputUtil.Type.KEYSYM.createFromCode(keyCode).getLocalizedText().getString());
        return String.join(" + ", parts);
    }

    private static void assignAutoBotKeySequence(String id, Set<Integer> keys) {
        if (!AUTOBOT_SUBSCRIPTIONS.contains(id)) { feedback("Сначала подпишись на этот навык.", "yellow"); return; }
        if (keys == null || keys.isEmpty() || keys.stream().anyMatch(key -> key < 32 || key > 348)) {
            feedback("Не удалось распознать комбинацию клавиш.", "yellow"); return;
        }
        Set<Integer> sequence = Set.copyOf(keys);
        if (AUTOBOT_BIND_KEY_SEQUENCES.entrySet().stream().anyMatch(entry -> !entry.getKey().equals(id) && entry.getValue().equals(sequence))) {
            feedback("Эта комбинация уже назначена другому навыку AutoBot.", "yellow"); return;
        }
        AUTOBOT_BIND_KEY_SEQUENCES.put(id, sequence);
        AUTOBOT_BIND_CODES.put(id, sequence.stream().min(Integer::compareTo).orElse(-1));
        AUTOBOT_BIND_MODIFIERS.remove(id);
        AUTOBOT_BIND_PREVIOUS.put(id, false);
        saveAutoBotData();
        feedback("Бинд AutoBot назначен: " + formatAutoBotKeySequence(sequence), "green");
    }

    private static boolean beginAutoBotAnchorReturn(MinecraftClient mc, String message) {
        if (hostAnchor == null || hostAnchorDimension == null || mc == null || mc.player == null || mc.world == null) {
            autobotReturning = false; autobotActiveSkillId = null; autobotReturnStartedAt = 0L;
            feedback("AutoBot: нет доступного Host Anchor — автоматический возврат невозможен.", "red");
            return false;
        }
        autobotReturning = true;
        autobotReturnStartedAt = System.currentTimeMillis();
        if (mc.world.getRegistryKey().equals(hostAnchorDimension)
                && mc.player.getEntityPos().distanceTo(hostAnchor) <= 5.0) {
            forcedAnchorReturnPending = true;
            returningToAnchor = false;
        } else {
            forcedAnchorReturnPending = false;
            startHomeRecovery(mc, hostAnchor, hostAnchorDimension);
        }
        feedback(message, "yellow");
        return true;
    }

    private static boolean startAutoBotPlayback(MinecraftClient mc, String id) {
        if (!HOST_RUNNING.get() || autobotRecording || autobotPlaybackActive || autobotReturning
                || hubRecording || hubReplayActive || hubRecoveryTriggered
                || healingTask != null || doctorPreparation != null || rescueNavigation != null || !RESCUE_QUEUE.isEmpty()
                || homeRecoveryActive || returningToAnchor || forcedAnchorReturnPending || rescueInteractionActive
                || mc == null || mc.player == null || mc.world == null) return false;
        if (hostAnchor == null || hostAnchorDimension == null) {
            feedback("AutoBot не запущен: у Host отсутствует проверенная точка возврата.", "red");
            return false;
        }
        AutoBotSkill skill;
        synchronized (AUTOBOT_SKILLS) { skill = AUTOBOT_SKILLS.get(id); }
        if (skill == null || skill.actions().isEmpty()) return false;
        autobotPlaybackActions = skill.actions();
        autobotActiveSkillId = id;
        autobotPlaybackIndex = 0;
        autobotPlaybackTicksLeft = 0;
        autobotPlaybackPauseTicks = 0;
        autobotPlaybackWaitStartedAt = 0L;
        resetAutoBotNavigationWait();
        autobotPlaybackActive = true;
        restoreView = null;
        spySneakForced = false;
        releaseHubReplayKeys(mc);
        mc.options.sneakKey.setPressed(false);
        feedback("AutoBot: выполняю «" + skill.name() + "».", "aqua");
        return true;
    }

    private static void resetAutoBotNavigationWait() {
        autobotNavigationWaitStartedAt = 0L;
        autobotNavigationStartPos = null;
        autobotNavigationLastPos = null;
        autobotNavigationStartDimension = null;
        autobotNavigationStableTicks = 0;
        autobotNavigationObservedMove = false;
    }

    /**
     * ChatScreen suppresses Minecraft's normal attack/use input dispatch. AutoBot still
     * writes the recorded key states (movement and camera), but attack/use must be
     * forwarded through the interaction manager while chat remains open.
     */
    private static void replayAutoBotChatActions(MinecraftClient mc, HubAction action) {
        if (mc == null || mc.player == null || mc.interactionManager == null) return;
        if (!(mc.currentScreen instanceof ChatScreen)) {
            autobotChatBreakingBlock = null;
            return;
        }

        if (action.use) {
            if (!autobotChatUseTriggered) {
                autobotChatUseTriggered = true;
                mc.interactionManager.interactItem(mc.player, Hand.MAIN_HAND);
            }
        } else {
            autobotChatUseTriggered = false;
            if (mc.player.isUsingItem()) mc.player.stopUsingItem();
        }

        if (!action.attack) {
            if (autobotChatBreakingBlock != null) {
                mc.interactionManager.cancelBlockBreaking();
                autobotChatBreakingBlock = null;
            }
            return;
        }

        HitResult target = mc.crosshairTarget;
        if (target instanceof net.minecraft.util.hit.EntityHitResult entityHit) {
            if (autobotChatBreakingBlock != null) {
                mc.interactionManager.cancelBlockBreaking();
                autobotChatBreakingBlock = null;
            }
            mc.interactionManager.attackEntity(mc.player, entityHit.getEntity());
            mc.player.swingHand(Hand.MAIN_HAND);
        } else if (target instanceof BlockHitResult blockHit) {
            BlockPos pos = blockHit.getBlockPos();
            if (autobotChatBreakingBlock == null || !autobotChatBreakingBlock.equals(pos)) {
                if (autobotChatBreakingBlock != null) mc.interactionManager.cancelBlockBreaking();
                autobotChatBreakingBlock = pos.toImmutable();
                mc.interactionManager.attackBlock(pos, blockHit.getSide());
            } else {
                mc.interactionManager.updateBlockBreakingProgress(pos, blockHit.getSide());
            }
        } else if (autobotChatBreakingBlock != null) {
            mc.interactionManager.cancelBlockBreaking();
            autobotChatBreakingBlock = null;
        }
    }

    private static void tickAutoBotPlayback(MinecraftClient mc) {
        if (mc == null || mc.player == null || mc.world == null || mc.interactionManager == null) {
            finishAutoBotPlayback(mc, false, "мир или соединение недоступны"); return;
        }
        if (autobotPlaybackPauseTicks > 0) { releaseHubReplayKeys(mc); autobotPlaybackPauseTicks--; return; }
        if (autobotPlaybackIndex >= autobotPlaybackActions.size()) {
            finishAutoBotPlayback(mc, true, "последовательность завершена"); return;
        }
        HubAction a = autobotPlaybackActions.get(autobotPlaybackIndex);
        if (a.menuSlot == -4) {
            releaseHubReplayKeys(mc);
            if ((mc.currentScreen != null && !(mc.currentScreen instanceof ChatScreen)) || mc.getNetworkHandler() == null) {
                if (autobotNavigationWaitStartedAt == 0L) autobotNavigationWaitStartedAt = System.currentTimeMillis();
                else if (System.currentTimeMillis() - autobotNavigationWaitStartedAt > 20000L)
                    finishAutoBotPlayback(mc, false, "не удалось закрыть экран перед командой навигации");
                return;
            }
            if (autobotNavigationWaitStartedAt == 0L) {
                mc.getNetworkHandler().sendChatCommand(a.menuTitle);
                autobotNavigationWaitStartedAt = System.currentTimeMillis();
                autobotNavigationStartPos = mc.player.getEntityPos();
                autobotNavigationLastPos = autobotNavigationStartPos;
                autobotNavigationStartDimension = mc.world.getRegistryKey();
                autobotNavigationStableTicks = 0;
                autobotNavigationObservedMove = false;
                return;
            }
            Vec3d currentPos = mc.player.getEntityPos();
            if (!Objects.equals(autobotNavigationStartDimension, mc.world.getRegistryKey())
                    || currentPos.squaredDistanceTo(autobotNavigationStartPos) > 1.0) autobotNavigationObservedMove = true;
            if (autobotNavigationLastPos != null && currentPos.squaredDistanceTo(autobotNavigationLastPos) > 0.04)
                autobotNavigationStableTicks = 0;
            else autobotNavigationStableTicks++;
            autobotNavigationLastPos = currentPos;
            long elapsed = System.currentTimeMillis() - autobotNavigationWaitStartedAt;
            // A teleport is complete once the new position has remained stable for
            // three client ticks. Do not add a second artificial pause before the
            // next recorded action; the next tick can immediately replay it.
            if ((autobotNavigationObservedMove && autobotNavigationStableTicks >= 3)
                    || (!autobotNavigationObservedMove && elapsed >= 650L)) {
                autobotPlaybackIndex++;
                autobotPlaybackWaitStartedAt = 0L;
                resetAutoBotNavigationWait();
                autobotPlaybackPauseTicks = 0;
            } else if (elapsed > 20000L) {
                finishAutoBotPlayback(mc, false, "сервер не завершил навигационную команду за 20 секунд");
            }
            return;
        }
        if (a.menuSlot == -5) {
            releaseHubReplayKeys(mc);
            if (!mc.world.getRegistryKey().getValue().toString().equals(a.blockDimension)) {
                if (autobotPlaybackWaitStartedAt == 0L) autobotPlaybackWaitStartedAt = System.currentTimeMillis();
                else if (System.currentTimeMillis() - autobotPlaybackWaitStartedAt > 20000L)
                    finishAutoBotPlayback(mc, false, "измерение записанного блока недоступно");
                return;
            }
            BlockPos targetPos = new BlockPos(a.blockX, a.blockY, a.blockZ);
            if (!mc.world.isChunkLoaded(targetPos)) {
                if (autobotPlaybackWaitStartedAt == 0L) autobotPlaybackWaitStartedAt = System.currentTimeMillis();
                else if (System.currentTimeMillis() - autobotPlaybackWaitStartedAt > 20000L)
                    finishAutoBotPlayback(mc, false, "записанный блок не загружен");
                return;
            }
            Vec3d targetHit = new Vec3d(a.hitX, a.hitY, a.hitZ);
            if (mc.player.getEyePos().squaredDistanceTo(targetHit) > Math.pow(mc.player.getBlockInteractionRange() + 0.15, 2)) {
                if (autobotPlaybackWaitStartedAt == 0L) autobotPlaybackWaitStartedAt = System.currentTimeMillis();
                else if (System.currentTimeMillis() - autobotPlaybackWaitStartedAt > 20000L)
                    finishAutoBotPlayback(mc, false, "не удалось подойти на расстояние взаимодействия с блоком");
                return;
            }
            aimAt(mc.player, targetHit);
            HitResult aimedHit = mc.player.raycast((float) mc.player.getBlockInteractionRange(), 1.0f, false);
            if (!(aimedHit instanceof BlockHitResult aimedBlock) || !aimedBlock.getBlockPos().equals(targetPos)) {
                if (autobotPlaybackWaitStartedAt == 0L) autobotPlaybackWaitStartedAt = System.currentTimeMillis();
                else if (System.currentTimeMillis() - autobotPlaybackWaitStartedAt > 5000L)
                    finishAutoBotPlayback(mc, false, "raycast не смог навестись на записанный блок");
                return;
            }
            Direction side;
            try { side = Direction.valueOf(a.blockSide); }
            catch (IllegalArgumentException invalidSide) { finishAutoBotPlayback(mc, false, "некорректная сторона записанного блока"); return; }
            Hand hand = a.blockHand == 1 ? Hand.OFF_HAND : Hand.MAIN_HAND;
            BlockHitResult replayHit = new BlockHitResult(targetHit, side, targetPos, false);
            ActionResult interaction = mc.interactionManager.interactBlock(mc.player, hand, replayHit);
            if (interaction.isAccepted()) {
                autobotPlaybackIndex++; autobotPlaybackWaitStartedAt = 0L; autobotBlockInteractionRetries = 0;
            } else if (++autobotBlockInteractionRetries >= 3) {
                finishAutoBotPlayback(mc, false, "Minecraft отклонил взаимодействие с записанным блоком");
            } else {
                autobotPlaybackWaitStartedAt = 0L;
            }
            return;
        }
        if (a.menuSlot == -2) {
            releaseHubReplayKeys(mc);
            if (mc.currentScreen instanceof HandledScreen<?> menu && menu.getTitle().getString().equals(a.menuTitle)) {
                autobotPlaybackIndex++; autobotPlaybackWaitStartedAt = 0L;
            } else if (autobotPlaybackWaitStartedAt == 0L) autobotPlaybackWaitStartedAt = System.currentTimeMillis();
            else if (System.currentTimeMillis() - autobotPlaybackWaitStartedAt > 20000L) finishAutoBotPlayback(mc, false, "не открылось меню «" + a.menuTitle + "»");
            return;
        }
        if (a.menuSlot == -3) {
            releaseHubReplayKeys(mc);
            if (!(mc.currentScreen instanceof HandledScreen<?>)) { autobotPlaybackIndex++; autobotPlaybackWaitStartedAt = 0L; }
            else if (autobotPlaybackWaitStartedAt == 0L) autobotPlaybackWaitStartedAt = System.currentTimeMillis();
            else if (System.currentTimeMillis() - autobotPlaybackWaitStartedAt > 20000L) finishAutoBotPlayback(mc, false, "меню не закрылось");
            return;
        }
        if (a.menuSlot >= 0) {
            releaseHubReplayKeys(mc);
            if (!(mc.currentScreen instanceof HandledScreen<?> menu) || !menu.getTitle().getString().equals(a.menuTitle)) {
                if (autobotPlaybackWaitStartedAt == 0L) autobotPlaybackWaitStartedAt = System.currentTimeMillis();
                else if (System.currentTimeMillis() - autobotPlaybackWaitStartedAt > 20000L) finishAutoBotPlayback(mc, false, "не найдено меню для клика");
                return;
            }
            net.minecraft.screen.slot.Slot target = null;
            for (net.minecraft.screen.slot.Slot slot : menu.getScreenHandler().slots) {
                ItemStack stack = slot.getStack();
                if (slot.id == a.menuSlot && (stack.isEmpty() ? "minecraft:air".equals(a.menuItemId) : itemId(stack).equals(a.menuItemId))) { target = slot; break; }
            }
            if (target == null) { finishAutoBotPlayback(mc, false, "записанный предмет/слот не найден"); return; }
            mc.interactionManager.clickSlot(menu.getScreenHandler().syncId, target.id, Math.max(0, Math.min(1, a.menuButton)), SlotActionType.PICKUP, mc.player);
            autobotPlaybackIndex++; autobotPlaybackWaitStartedAt = 0L; return;
        }
        if (mc.currentScreen != null && !(mc.currentScreen instanceof ChatScreen)) {
            releaseHubReplayKeys(mc);
            if (autobotPlaybackWaitStartedAt == 0L) autobotPlaybackWaitStartedAt = System.currentTimeMillis();
            else if (System.currentTimeMillis() - autobotPlaybackWaitStartedAt > 20000L)
                finishAutoBotPlayback(mc, false, "неожиданный экран блокирует воспроизведение");
            return;
        }
        autobotPlaybackWaitStartedAt = 0L;
        if (autobotPlaybackTicksLeft <= 0) {
            int selected = Math.max(0, Math.min(8, a.selectedSlot));
            if (a.heldItemId != null && !a.heldItemId.isEmpty()) {
                ItemStack current = mc.player.getInventory().getStack(selected);
                if (!itemId(current).equals(a.heldItemId)) for (int i = 0; i < 9; i++)
                    if (itemId(mc.player.getInventory().getStack(i)).equals(a.heldItemId)) { selected = i; break; }
            }
            mc.player.getInventory().setSelectedSlot(selected);
            mc.player.setYaw(a.yaw); mc.player.setPitch(a.pitch);
            setHubReplayKeys(mc, a);
            autobotPlaybackTicksLeft = Math.max(1, a.durationTicks);
        }
        if (mc.currentScreen instanceof ChatScreen) replayAutoBotChatActions(mc, a);
        autobotPlaybackTicksLeft--;
        if (autobotPlaybackTicksLeft <= 0) autobotPlaybackIndex++;
    }

    private static void finishAutoBotPlayback(MinecraftClient mc, boolean success, String reason) {
        releaseHubReplayKeys(mc);
        if (mc != null && mc.interactionManager != null && autobotChatBreakingBlock != null)
            mc.interactionManager.cancelBlockBreaking();
        autobotChatBreakingBlock = null;
        autobotChatUseTriggered = false;
        if (mc != null && mc.player != null && mc.player.isUsingItem()) mc.player.stopUsingItem();
        autobotPlaybackActive = false;
        autobotPlaybackActions = List.of();
        autobotPlaybackIndex = 0; autobotPlaybackTicksLeft = 0; autobotPlaybackPauseTicks = 0; autobotPlaybackWaitStartedAt = 0L;
        resetAutoBotNavigationWait();
        if (!success) {
            feedback("AutoBot остановлен: " + reason + ".", "red");
            if (hostAnchor != null && hostAnchorDimension != null && mc != null && mc.player != null && mc.world != null) {
                autobotReturning = true; autobotReturnStartedAt = System.currentTimeMillis();
                if (mc.world.getRegistryKey().equals(hostAnchorDimension) && mc.player.getEntityPos().distanceTo(hostAnchor) <= 5.0) forcedAnchorReturnPending = true;
                else startHomeRecovery(mc, hostAnchor, hostAnchorDimension);
            } else autobotActiveSkillId = null;
            return;
        }
        beginAutoBotAnchorReturn(mc, "AutoBot: последовательность завершена. Возвращаюсь на точку Host; MODEL BUSY сохранён.");
    }

    private static void abortAutoBotReturn(MinecraftClient mc, String reason) {
        releaseHubReplayKeys(mc);
        autobotReturning = false; autobotActiveSkillId = null; autobotReturnStartedAt = 0L;
        forcedAnchorReturnPending = false; returningToAnchor = false;
        homeRecoveryActive = false; homeRecoveryCommandIssued = false;
        homeRecoveryCooldownPending = false; homeRecoverySuggestionsPending = false;
        homeRecoveryTabFallbackRequested = false; homeRecoveryWalkPending = false;
        watchdogNavigation = null; watchdogNavigationTarget = null; watchdogBlockedDoors.clear();
        feedback("AutoBot: возврат прерван (" + reason + "). Состояние восстановления сброшено, клавиши освобождены.", "red");
    }

    private static void tickAutoBotReturn(MinecraftClient mc) {
        if (autobotReturnStartedAt > 0L && System.currentTimeMillis() - autobotReturnStartedAt > 120_000L) {
            abortAutoBotReturn(mc, "превышено ограничение 120 секунд");
            return;
        }
        if (mc == null || mc.player == null || mc.world == null) return;
        if (mc.world.getRegistryKey().equals(hostAnchorDimension)
                && mc.player.getEntityPos().distanceTo(hostAnchor) <= 0.9 && canStandAt(mc.world, mc.player.getBlockPos())) {
            releaseHubReplayKeys(mc);
            autobotReturning = false; autobotActiveSkillId = null; autobotReturnStartedAt = 0L;
            forcedAnchorReturnPending = false; returningToAnchor = false;
            feedback("AutoBot завершён. Farex вернулся на точку Host.", "green");
            return;
        }
        if (homeRecoveryActive) { tickHomeRecovery(mc); return; }
        if (mc.world.getRegistryKey().equals(hostAnchorDimension)) {
            forcedAnchorReturnPending = true;
            tickReturnToAnchor(mc);
            return;
        }
        startHomeRecovery(mc, hostAnchor, hostAnchorDimension);
    }

    private static Path hubRouteFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("autofarexpull-hub-route.properties");
    }
    private static String hubEncode(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
    }
    private static String hubDecode(String value) {
        if (value == null || value.isEmpty()) return "";
        try { return new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8); }
        catch (IllegalArgumentException ignored) { return ""; }
    }
    private static String encodeHubAction(HubAction a) {
        return a.durationTicks+"|"+a.yaw+"|"+a.pitch+"|"+a.selectedSlot+"|"+hubEncode(a.heldItemId)
                +"|"+(a.forward?1:0)+"|"+(a.back?1:0)+"|"+(a.left?1:0)+"|"+(a.right?1:0)
                +"|"+(a.jump?1:0)+"|"+(a.sneak?1:0)+"|"+(a.sprint?1:0)+"|"+(a.use?1:0)+"|"+(a.attack?1:0)
                +"|"+hubEncode(a.menuTitle)+"|"+a.menuSlot+"|"+hubEncode(a.menuItemId)+"|"+hubEncode(a.menuItemName)+"|"+a.menuButton
                +"|"+a.blockX+"|"+a.blockY+"|"+a.blockZ+"|"+hubEncode(a.blockSide)+"|"+a.hitX+"|"+a.hitY+"|"+a.hitZ
                +"|"+hubEncode(a.blockDimension)+"|"+a.blockHand;
    }
    private static HubAction decodeHubAction(String value) {
        String[] p=value.split("\\|",-1); if(p.length!=19 && p.length!=28)return null;
        try {
            HubAction base = new HubAction(Math.max(0,Integer.parseInt(p[0])),Float.parseFloat(p[1]),Float.parseFloat(p[2]),
                    Integer.parseInt(p[3]),hubDecode(p[4]),"1".equals(p[5]),"1".equals(p[6]),"1".equals(p[7]),
                    "1".equals(p[8]),"1".equals(p[9]),"1".equals(p[10]),"1".equals(p[11]),"1".equals(p[12]),
                    "1".equals(p[13]),hubDecode(p[14]),Integer.parseInt(p[15]),hubDecode(p[16]),hubDecode(p[17]),Integer.parseInt(p[18]));
            if(p.length==19)return base;
            return new HubAction(base.durationTicks,base.yaw,base.pitch,base.selectedSlot,base.heldItemId,base.forward,base.back,
                    base.left,base.right,base.jump,base.sneak,base.sprint,base.use,base.attack,base.menuTitle,base.menuSlot,
                    base.menuItemId,base.menuItemName,base.menuButton,Integer.parseInt(p[19]),Integer.parseInt(p[20]),
                    Integer.parseInt(p[21]),hubDecode(p[22]),Double.parseDouble(p[23]),Double.parseDouble(p[24]),
                    Double.parseDouble(p[25]),hubDecode(p[26]),Integer.parseInt(p[27]));
        } catch(RuntimeException e){return null;}
    }
    private static String itemId(ItemStack stack) {
        return stack == null || stack.isEmpty() ? "minecraft:air" : Registries.ITEM.getId(stack.getItem()).toString();
    }

    private static boolean savedHostPasswordMissing() {
        return savedHostPassword == null || savedHostPassword.isBlank();
    }

    private static boolean isAtSavedHostPoint(MinecraftClient mc, String address) {
        return mc != null && mc.player != null && mc.world != null && address != null
                && savedHostServer != null && savedHostServer.equalsIgnoreCase(address.trim())
                && savedHostDimension != null
                && savedHostDimension.equals(mc.world.getRegistryKey().getValue().toString())
                && Math.abs(mc.player.getX() - savedHostX) <= 2.0
                && Math.abs(mc.player.getY() - savedHostY) <= 2.0
                && Math.abs(mc.player.getZ() - savedHostZ) <= 2.0;
    }

    private static void loadHubRoute() {
        hubRoute.clear(); Path file=hubRouteFile(); if(!Files.isRegularFile(file))return;
        Properties p=new Properties();
        try(Reader reader=Files.newBufferedReader(file,StandardCharsets.UTF_8)){
            p.load(reader); hubRouteServerAddress=p.getProperty("server"); hubSpawnDimension=p.getProperty("spawn.dimension");
            hubSpawnX=Double.parseDouble(p.getProperty("spawn.x","0"));hubSpawnY=Double.parseDouble(p.getProperty("spawn.y","0"));hubSpawnZ=Double.parseDouble(p.getProperty("spawn.z","0"));
            hubTargetDimension=p.getProperty("target.dimension");hubTargetX=Double.parseDouble(p.getProperty("target.x","0"));
            hubTargetY=Double.parseDouble(p.getProperty("target.y","0"));hubTargetZ=Double.parseDouble(p.getProperty("target.z","0"));
            hubRouteFinalized=Boolean.parseBoolean(p.getProperty("finalized","false"));
            int count=Math.max(0,Math.min(60000,Integer.parseInt(p.getProperty("actions.count","0"))));
            for(int i=0;i<count;i++){HubAction a=decodeHubAction(p.getProperty("action."+i,""));if(a!=null)hubRoute.add(a);}
            if(hubRouteServerAddress!=null&&!ServerAddress.isValid(hubRouteServerAddress))hubRouteServerAddress=null;
            if(hubTargetDimension!=null&&Identifier.tryParse(hubTargetDimension)==null)hubRouteFinalized=false;
        }catch(Exception e){hubRoute.clear();hubRouteFinalized=false;System.out.println(TAG+"Could not load HUB route: "+e.getMessage());}
    }
    private static void saveHubRoute() {
        Properties p=new Properties();
        try{
            if(hubRouteServerAddress!=null)p.setProperty("server",hubRouteServerAddress);
            if(hubSpawnDimension!=null)p.setProperty("spawn.dimension",hubSpawnDimension);
            p.setProperty("spawn.x",Double.toString(hubSpawnX));p.setProperty("spawn.y",Double.toString(hubSpawnY));p.setProperty("spawn.z",Double.toString(hubSpawnZ));
            if(hubTargetDimension!=null)p.setProperty("target.dimension",hubTargetDimension);
            p.setProperty("target.x",Double.toString(hubTargetX));p.setProperty("target.y",Double.toString(hubTargetY));p.setProperty("target.z",Double.toString(hubTargetZ));
            p.setProperty("finalized",Boolean.toString(hubRouteFinalized));int count=Math.min(60000,hubRoute.size());p.setProperty("actions.count",Integer.toString(count));
            for(int i=0;i<count;i++)p.setProperty("action."+i,encodeHubAction(hubRoute.get(i)));
            Path file=hubRouteFile();Files.createDirectories(file.getParent());
            try(Writer writer=Files.newBufferedWriter(file,StandardCharsets.UTF_8)){p.store(writer,"AutoFarexPull recorded HUB return route");}
        }catch(Exception e){feedback("Не удалось сохранить маршрут HUB: "+e.getMessage(),"red");}
    }
    private static void beginHubRecording(MinecraftClient mc,ServerInfo server) {
        if(mc==null||mc.player==null||mc.world==null||server==null||server.address==null)return;
        hubRoute.clear();hubRouteServerAddress=server.address.trim().toLowerCase(Locale.ROOT);
        hubSpawnDimension=mc.world.getRegistryKey().getValue().toString();hubSpawnX=mc.player.getX();hubSpawnY=mc.player.getY();hubSpawnZ=mc.player.getZ();
        hubTargetDimension=null;hubRouteFinalized=false;hubRecording=true;hubRecoveryTriggered=false;hubReplayActive=false;
        hubReplayIndex=0;hubReplayTicksLeft=0;hubLastScreenTitle=null;hubReplayFailed=false;
        homeRecoveryActive=false;homeRecoveryCommandIssued=false;homeRecoverySuggestionsPending=false;
        homeRecoveryTabFallbackRequested=false;homeRecoveryGeneration++;
        forcedAnchorReturnPending=false;returningToAnchor=false;watchdogNavigation=null;watchdogNavigationTarget=null;
        watchdogBlockedDoors.clear();
    }
    private static void tickHubRecorder(MinecraftClient mc, ServerInfo server) {
        if (mc == null || mc.player == null || mc.world == null || server == null || server.address == null) return;
        String address = server.address.trim().toLowerCase(Locale.ROOT);
        if (hubRecording && !address.equalsIgnoreCase(hubRouteServerAddress)) {
            hubRecording = false;
            hubLastScreenTitle = null;
            releaseHubReplayKeys(mc);
            feedback("Запись HUB остановлена: подключение к другому серверу.", "yellow");
            return;
        }
        if (hubRecording) {
            if (isAtSavedHostPoint(mc, address)) {
                finalizeHubRoute(mc);
                return;
            }
            recordHubFrame(mc);
            return;
        }
        if (hubRouteFinalized || savedHostServer == null || !savedHostServer.equalsIgnoreCase(address)
                || savedHostDimension == null || savedHostPasswordMissing()) return;
        if (isAtSavedHostPoint(mc, address)) return;
        if (hubRouteServerAddress != null && !hubRouteServerAddress.equalsIgnoreCase(address)) return;
        beginHubRecording(mc, server);
        recordHubFrame(mc);
        feedback("Обнаружен HUB на привязанном сервере. Автоматически записываю маршрут до Host.", "aqua");
    }
    private static void finalizeHubRoute(MinecraftClient mc) {
        if (mc == null || mc.player == null || mc.world == null) return;
        ServerInfo server = mc.getCurrentServerEntry();
        if (server == null || server.address == null || server.address.isBlank()
                || !ServerAddress.isValid(server.address)) return;
        String address = server.address.trim().toLowerCase(Locale.ROOT);
        if (!hubRecording || !address.equalsIgnoreCase(hubRouteServerAddress)) {
            feedback("Нельзя сохранить HUB-маршрут: активная запись для этого сервера не найдена.", "red");
            return;
        }
        recordHubFrame(mc);
        hubTargetDimension = mc.world.getRegistryKey().getValue().toString();
        hubTargetX = mc.player.getX();
        hubTargetY = mc.player.getY();
        hubTargetZ = mc.player.getZ();
        hubRouteFinalized = !hubRoute.isEmpty();
        hubRecording = false;
        hubRecoveryTriggered = false;
        hubReplayActive = false;
        hubLastScreenTitle = null;
        saveHubRoute();
        feedback("Маршрут HUB сохранён: " + hubRoute.size() + " действий. Сервер: " + hubRouteServerAddress, "green");
    }
    private static void recordHubFrame(MinecraftClient mc) {
        if (!hubRecording || mc == null || mc.player == null || mc.world == null || hubRoute.size() >= 60000) return;
        ClientPlayerEntity p = mc.player;
        if (mc.currentScreen instanceof HandledScreen<?> menu) {
            String title = menu.getTitle().getString();
            if (!Objects.equals(title, hubLastScreenTitle)) {
                hubRoute.add(new HubAction(0, p.getYaw(), p.getPitch(), p.getInventory().getSelectedSlot(),
                        itemId(p.getMainHandStack()), false, false, false, false, false, false, false, false, false,
                        title, -2, "", "", 0));
                hubLastScreenTitle = title;
            }
            return;
        }
        if (hubLastScreenTitle != null) {
            hubRoute.add(new HubAction(0, p.getYaw(), p.getPitch(), p.getInventory().getSelectedSlot(),
                    itemId(p.getMainHandStack()), false, false, false, false, false, false, false, false, false,
                    hubLastScreenTitle, -3, "", "", 0));
            hubLastScreenTitle = null;
        }
        HubAction a = new HubAction(1, p.getYaw(), p.getPitch(), p.getInventory().getSelectedSlot(), itemId(p.getMainHandStack()),
                mc.options.forwardKey.isPressed(), mc.options.backKey.isPressed(), mc.options.leftKey.isPressed(),
                mc.options.rightKey.isPressed(), mc.options.jumpKey.isPressed(), mc.options.sneakKey.isPressed(),
                mc.options.sprintKey.isPressed(), mc.options.useKey.isPressed(), mc.options.attackKey.isPressed(),
                "", -1, "", "", 0);
        if (!hubRoute.isEmpty()) {
            int i = hubRoute.size() - 1;
            HubAction last = hubRoute.get(i);
            if (last.sameInput(a) && last.durationTicks < 12000) {
                hubRoute.set(i, last.withDuration(last.durationTicks + 1));
                return;
            }
        }
        hubRoute.add(a);
    }
    private static void recordHubMenuClick(Screen screen, double mouseX, double mouseY, int button) {
        if (!hubRecording || !(screen instanceof HandledScreen<?> menu) || hubRoute.size() >= 60000) return;
        try {
            net.minecraft.screen.slot.Slot slot = ((HandledScreenAccessor) menu)
                    .autofarexpull$invokeGetSlotAt(mouseX, mouseY);
            if (slot == null) return;
            ItemStack stack = slot.getStack();
            hubRoute.add(new HubAction(0, 0, 0, -1, "", false, false, false, false, false, false,
                    false, false, false, menu.getTitle().getString(), slot.id,
                    itemId(stack), stack.isEmpty() ? "" : stack.getName().getString(), Math.max(0, Math.min(1, button))));
        } catch (RuntimeException ignored) { }
    }
    private static void setHubReplayKeys(MinecraftClient mc,HubAction a) {
        mc.options.forwardKey.setPressed(a.forward);mc.options.backKey.setPressed(a.back);mc.options.leftKey.setPressed(a.left);
        mc.options.rightKey.setPressed(a.right);mc.options.jumpKey.setPressed(a.jump);mc.options.sneakKey.setPressed(a.sneak);
        mc.options.sprintKey.setPressed(a.sprint);mc.options.useKey.setPressed(a.use);mc.options.attackKey.setPressed(a.attack);
    }
    private static void releaseHubReplayKeys(MinecraftClient mc) {
        if(mc==null||mc.options==null)return;
        mc.options.forwardKey.setPressed(false);mc.options.backKey.setPressed(false);mc.options.leftKey.setPressed(false);
        mc.options.rightKey.setPressed(false);mc.options.jumpKey.setPressed(false);mc.options.sneakKey.setPressed(false);
        mc.options.sprintKey.setPressed(false);mc.options.useKey.setPressed(false);mc.options.attackKey.setPressed(false);
    }
    private static boolean hubAtTarget(MinecraftClient mc) {
        return mc!=null&&mc.player!=null&&mc.world!=null&&hubTargetDimension!=null
                &&hubTargetDimension.equals(mc.world.getRegistryKey().getValue().toString())
                &&mc.player.getEntityPos().squaredDistanceTo(new Vec3d(hubTargetX,hubTargetY,hubTargetZ))<=4.0;
    }
    private static void finishHubRecovery(MinecraftClient mc) {
        releaseHubReplayKeys(mc);
        hubReplayActive = false;
        hubRecording = false;
        hubRecoveryTriggered = false;
        hubReplayFailed = false;
        hubReplayIndex = 0;
        hubReplayTicksLeft = 0;
        hubReplayWaitStartedAt = 0L;
        if (mc != null && mc.player != null && mc.world != null) {
            hostAnchor = new Vec3d(hubTargetX, hubTargetY, hubTargetZ);
            hostAnchorDimension = mc.world.getRegistryKey();
            lastObservedPosition = mc.player.getEntityPos();
            lastObservedDimension = mc.world.getRegistryKey();
            lastObservedAlive = true;
            trustedRejoinCheckPending = false;
            forcedAnchorReturnPending = false;
            returningToAnchor = false;
            watchdogNavigation = null;
            watchdogNavigationTarget = null;
            watchdogBlockedDoors.clear();
            persistTrustedLocation(mc);
            if (!HOST_RUNNING.get() && "HOST".equals(savedRole) && autoHostEnabled
                    && savedHostPassword != null && !savedHostPassword.isBlank()) {
                feedback("Точка Host достигнута. Восстанавливаю Host-сессию...", "aqua");
                startHost(savedHostPassword, false);
            }
        }
        feedback("Farex вернулся на сохранённую точку Host. Воспроизведение HUB завершено.", "green");
    }
    private static void startHubHomeFallback(MinecraftClient mc, Vec3d target, RegistryKey<World> dimension) {
        releaseHubReplayKeys(mc);
        hubReplayActive = false;
        hubRecoveryTriggered = false;
        hubReplayIndex = 0;
        hubReplayTicksLeft = 0;
        feedback("HUB-маршрут недоступен или не распознан. /home не вызывается; требуется запись маршрута через /afp record hub.", "red");
    }
    private static void startHubReplay(MinecraftClient mc) {
        if (hubRoute.isEmpty() || !hubRouteFinalized) {
            feedback("Сохранённый HUB-маршрут пуст или не завершён. Используй /afp record hub.", "red");
            hubRecoveryTriggered = false;
            return;
        }
        if (returningToAnchor) abortReturn(mc);
        homeRecoveryActive=false;homeRecoveryCommandIssued=false;homeRecoverySuggestionsPending=false;
        homeRecoveryTabFallbackRequested=false;homeRecoveryGeneration++;
        releaseHubReplayKeys(mc);
        hubReplayActive = true;
        hubRecoveryTriggered = true;
        hubReplayFailed = false;
        hubReplayIndex = 0;
        hubReplayTicksLeft = 0;
        hubReplayWaitStartedAt = 0L;
        feedback("Обнаружен HUB. Воспроизвожу сохранённые действия и GUI-клики до точки Host...", "aqua");
    }
    private static void failHubReplay(MinecraftClient mc, String reason) {
        releaseHubReplayKeys(mc);
        hubReplayActive = false;
        hubRecoveryTriggered = false;
        hubReplayFailed = true;
        hubReplayIndex = 0;
        hubReplayTicksLeft = 0;
        hubReplayWaitStartedAt = 0L;
        feedback("Воспроизведение HUB остановлено: " + reason + ". Маршрут не заменён и /home не вызывается.", "red");
    }

    private static void tickHubReplay(MinecraftClient mc) {
        if (!hubReplayActive || mc == null || mc.player == null || mc.world == null) return;
        if (hubAtTarget(mc)) { finishHubRecovery(mc); return; }
        if (hubReplayIndex >= hubRoute.size()) {
            releaseHubReplayKeys(mc);
            hubReplayActive = false;
            hubRecoveryTriggered = false;
            hubReplayFailed = true;
            hubReplayIndex = 0;
            hubReplayTicksLeft = 0;
            feedback("Маршрут HUB закончился, но точка Host не достигнута. Replay остановлен без вызова /home.", "red");
            return;
        }
        HubAction a = hubRoute.get(hubReplayIndex);
        if (a.menuSlot == -2) {
            releaseHubReplayKeys(mc);
            if (mc.currentScreen instanceof HandledScreen<?> menu
                    && menu.getTitle().getString().equals(a.menuTitle)) {
                hubReplayIndex++; hubReplayWaitStartedAt = 0L;
            } else {
                if (hubReplayWaitStartedAt == 0L) hubReplayWaitStartedAt = System.currentTimeMillis();
                else if (System.currentTimeMillis() - hubReplayWaitStartedAt > 20000L)
                    failHubReplay(mc, "ожидание открытия меню «" + a.menuTitle + "» превысило 20 секунд");
            }
            return;
        }
        if (a.menuSlot == -3) {
            releaseHubReplayKeys(mc);
            if (!(mc.currentScreen instanceof HandledScreen<?>)) {
                hubReplayIndex++; hubReplayWaitStartedAt = 0L;
            } else {
                if (hubReplayWaitStartedAt == 0L) hubReplayWaitStartedAt = System.currentTimeMillis();
                else if (System.currentTimeMillis() - hubReplayWaitStartedAt > 20000L)
                    failHubReplay(mc, "меню «" + a.menuTitle + "» не закрылось");
            }
            return;
        }
        if (a.menuSlot >= 0) {
            releaseHubReplayKeys(mc);
            if (!(mc.currentScreen instanceof HandledScreen<?> menu)
                    || !menu.getTitle().getString().equals(a.menuTitle)) {
                if (hubReplayWaitStartedAt == 0L) hubReplayWaitStartedAt = System.currentTimeMillis();
                else if (System.currentTimeMillis() - hubReplayWaitStartedAt > 20000L)
                    failHubReplay(mc, "ожидание меню для клика превысило 20 секунд");
                return;
            }
            net.minecraft.screen.slot.Slot target = null;
            net.minecraft.screen.slot.Slot sameSlotFallback = null;
            net.minecraft.screen.slot.Slot uniqueItemFallback = null;
            int matchingItemCount = 0;
            for (net.minecraft.screen.slot.Slot slot : menu.getScreenHandler().slots) {
                ItemStack stack = slot.getStack();
                if (slot.id == a.menuSlot) {
                    if ("minecraft:air".equals(a.menuItemId)) {
                        if (stack.isEmpty()) { target = slot; break; }
                    } else if (!stack.isEmpty() && itemId(stack).equals(a.menuItemId)) {
                        // Prefer the exact recorded name, but keep the same slot/item as a
                        // fallback: server menus can decorate or localize names differently
                        // between the first visit and a later replay.
                        if (a.menuItemName == null || a.menuItemName.isEmpty()
                                || stack.getName().getString().equals(a.menuItemName)) {
                            target = slot;
                            break;
                        }
                        sameSlotFallback = slot;
                    }
                }
                if (!"minecraft:air".equals(a.menuItemId) && !stack.isEmpty()
                        && itemId(stack).equals(a.menuItemId)) {
                    matchingItemCount++;
                    uniqueItemFallback = slot;
                    if (a.menuItemName != null && !a.menuItemName.isEmpty()
                            && stack.getName().getString().equals(a.menuItemName)) {
                        target = slot;
                    }
                }
            }
            if (target == null) target = sameSlotFallback;
            // If the menu layout shifted, only fall back to item identity when it is
            // unambiguous. Never guess between several identical menu icons.
            if (target == null && matchingItemCount == 1) target = uniqueItemFallback;
            if (target == null) {
                if (hubReplayWaitStartedAt == 0L) hubReplayWaitStartedAt = System.currentTimeMillis();
                else if (System.currentTimeMillis() - hubReplayWaitStartedAt > 20000L)
                    failHubReplay(mc, "в меню не найден записанный слот " + a.menuSlot);
                return;
            }
            hubReplayWaitStartedAt = 0L;
            mc.interactionManager.clickSlot(menu.getScreenHandler().syncId, target.id,
                    Math.max(0, Math.min(1, a.menuButton)), SlotActionType.PICKUP, mc.player);
            hubReplayIndex++;
            return;
        }
        if (mc.currentScreen != null && !(mc.currentScreen instanceof ChatScreen)) { releaseHubReplayKeys(mc); return; }
        if (hubReplayTicksLeft <= 0) {
            int selected = Math.max(0, Math.min(8, a.selectedSlot));
            if (a.heldItemId != null && !a.heldItemId.isEmpty()) {
                ItemStack current = mc.player.getInventory().getStack(selected);
                if (!itemId(current).equals(a.heldItemId)) {
                    for (int i = 0; i < 9; i++) {
                        if (itemId(mc.player.getInventory().getStack(i)).equals(a.heldItemId)) { selected = i; break; }
                    }
                }
            }
            mc.player.getInventory().setSelectedSlot(selected);
            mc.player.setYaw(a.yaw);
            mc.player.setPitch(a.pitch);
            setHubReplayKeys(mc, a);
            hubReplayTicksLeft = Math.max(1, a.durationTicks);
        }
        hubReplayTicksLeft--;
        if (hubReplayTicksLeft <= 0) hubReplayIndex++;
    }
    private static boolean hubRouteHasUsefulActions() {
        HubAction first = null;
        for (HubAction action : hubRoute) {
            if (action.menuSlot >= 0 || action.forward || action.back || action.left || action.right
                    || action.jump || action.sneak || action.sprint || action.use || action.attack) return true;
            if (first == null) first = action;
            else if (Math.abs(action.yaw - first.yaw) > 2.0f || Math.abs(action.pitch - first.pitch) > 2.0f
                    || action.selectedSlot != first.selectedSlot
                    || !Objects.equals(action.heldItemId, first.heldItemId)) return true;
        }
        return false;
    }

    private static void tickHubRecovery(MinecraftClient mc, ServerInfo current) {
        if (mc == null || mc.player == null || mc.world == null || current == null || current.address == null
                || healingTask != null || rescueNavigation != null) return;
        String address = current.address.trim().toLowerCase(Locale.ROOT);
        if (savedHostServer == null || !savedHostServer.equalsIgnoreCase(address)) return;
        if (hubRouteServerAddress != null && !hubRouteServerAddress.equalsIgnoreCase(address)) return;
        if (!isAtSavedHostPoint(mc, address) && homeRecoveryActive) {
            homeRecoveryActive=false;homeRecoveryCommandIssued=false;homeRecoverySuggestionsPending=false;
            homeRecoveryTabFallbackRequested=false;homeRecoveryGeneration++;
        }
        if (savedHostDimension != null && (hostAnchor == null || hostAnchorDimension == null)) {
            Identifier id = Identifier.tryParse(savedHostDimension);
            if (id != null) {
                hostAnchor = new Vec3d(savedHostX, savedHostY, savedHostZ);
                hostAnchorDimension = RegistryKey.of(RegistryKeys.WORLD, id);
            }
        }
        if (hubReplayActive) { tickHubReplay(mc); return; }
        if (hubRecording || autobotRecording) return;
        if (isAtSavedHostPoint(mc, address)) {
            if (hubRecoveryTriggered) finishHubRecovery(mc);
            else if (!HOST_RUNNING.get() && "HOST".equals(savedRole) && autoHostEnabled
                    && savedHostPassword != null && !savedHostPassword.isBlank()) {
                startHost(savedHostPassword, false);
            }
            return;
        }
        if (!hubRouteFinalized || !address.equalsIgnoreCase(hubRouteServerAddress) || hubReplayFailed) return;
        // The route is bound to this exact server. Any position on that server
        // other than the saved Host point is treated as the HUB/re-entry state.
        hubRecoveryTriggered = true;
        startHubReplay(mc);
    }

    private static void setMinecraftReconnectState(String state, String notice) {
        if (!reconnectStateDetectionEnabled || state == null || state.isBlank()) return;
        long now = System.currentTimeMillis();
        if (state.equals(minecraftReconnectState) && now - lastReconnectStateNoticeAt < 30_000L) return;
        minecraftReconnectState = state; lastReconnectStateNoticeAt = now;
        if (notice != null && !notice.isBlank()) feedback("[Minecraft Reconnect] " + notice, "yellow");
    }

    

        private static boolean isTrustedReconnectLocation(MinecraftClient mc) {
        if (mc == null || mc.player == null || mc.world == null || lastTrustedServerAddress == null || lastTrustedDimension == null) return false;
        ServerInfo current = mc.getCurrentServerEntry();
        if (current == null || current.address == null || !current.address.equalsIgnoreCase(lastTrustedServerAddress)) return false;
        if (!mc.world.getRegistryKey().getValue().toString().equals(lastTrustedDimension)) return false;
        Vec3d trusted = new Vec3d(lastTrustedX + 0.5, lastTrustedY, lastTrustedZ + 0.5);
        return mc.player.getEntityPos().squaredDistanceTo(trusted) <= 1.0 && canStandAt(mc.world, mc.player.getBlockPos());
    }

    

    

    

    

    

    

    

        

        

    

    

    


    

    

        private static void recordReconnectStateMessage(String rawMessage) {
        if (!reconnectStateDetectionEnabled || rawMessage == null || rawMessage.isBlank()) return;
        String lower = rawMessage.toLowerCase(Locale.ROOT);
        if (lower.contains("captcha") || lower.contains("капч") || lower.contains("verify that you")
                || lower.contains("подтвердите, что вы"))
            setMinecraftReconnectState("CAPTCHA", "Сервер требует капчу или проверку. Автоматические действия остановлены.");
        else if (lower.contains("queue") || lower.contains("очеред") || lower.contains("в очереди"))
            setMinecraftReconnectState("QUEUE", "Сервер поместил подключение в очередь. Ожидаю без повторных попыток входа.");
        else if (lower.contains("maintenance") || lower.contains("техработ") || lower.contains("технические работы")
                || lower.contains("server is restarting") || lower.contains("сервер перезапускается"))
            setMinecraftReconnectState("MAINTENANCE", "Сервер сообщил о технических работах или перезапуске.");
        else if (lower.contains("jail") || lower.contains("jailed") || lower.contains("prison")
                || lower.contains("тюрьм") || lower.contains("изолятор"))
            setMinecraftReconnectState("JAIL", "Обнаружено сообщение о тюрьме или ограничении. Автоматические действия остановлены.");
        else if (lower.contains("welcome") || lower.contains("добро пожаловать")
                || lower.contains("joined the game") || lower.contains("вы вошли на сервер"))
            setMinecraftReconnectState("CONNECTED", "Сообщение о входе на сервер получено.");
    }

    private static void recordHomeCooldownMessage(String rawMessage) {
        if (rawMessage == null || rawMessage.isBlank()) return;
        String lower = rawMessage.toLowerCase(Locale.ROOT);
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc == null || mc.world == null) return;
        long now = System.currentTimeMillis();
        boolean recentRecoveryCommand = homeRecoveryActive && homeRecoveryCommandIssued && now - homeRecoveryCommandStartedAt <= 8000L;
        boolean mentionsHome = lower.contains("/home") || lower.matches(".*\\bhome\\b.*") || lower.contains("дом");
        boolean mentionsCooldown = lower.contains("wait") || lower.contains("cooldown") || lower.contains("подожд")
                || lower.contains("повтор") || lower.contains("через") || lower.contains("again")
                || lower.contains("нельзя") || lower.contains("доступна") || lower.contains("доступен")
                || lower.contains("cannot") || lower.contains("can't") || lower.contains("available");
        if (!mentionsCooldown || (!mentionsHome && !recentRecoveryCommand)) return;
        Matcher matcher = HOME_COOLDOWN_DURATION.matcher(rawMessage);
        if (!matcher.find()) return;
        try {
            long amount = Long.parseLong(matcher.group(1));
            if (amount <= 0L) return;
            String unit = matcher.group(2).toLowerCase(Locale.ROOT);
            long multiplier = unit.startsWith("m") || unit.startsWith("мин") ? 60_000L : 1000L;
            long duration = Math.min(86_400_000L, Math.multiplyExact(amount, multiplier));
            long until = now + duration + 1000L;
            String serverHash = pearlServerFingerprint(mc);
            if (serverHash == null || !serverHash.matches("[a-f0-9]{64}")) return;
            long previousUntil = HOME_COOLDOWN_UNTIL.getOrDefault(serverHash, 0L);
            long acceptedUntil = Math.max(previousUntil, until);
            if (mergeHomeCooldown(serverHash, acceptedUntil)) {
                feedback("Сервер ограничил /home: запомнил задержку " + (duration / 1000L) + " сек. для этого сервера.", "yellow");
            }
            if (recentRecoveryCommand) {
                homeRecoveryCooldownPending = true;
                homeRecoveryNextActionAt = acceptedUntil;
            }
            if (HOST_RUNNING.get() && homeCooldownSharingEnabled) {
                String frame = "COOLDOWN|" + serverHash + "|" + acceptedUntil;
                for (ClientPeer peer : PEERS.values()) try { peer.connection.writeLine(frame); } catch (Exception ignored) { }
                publishSharedHomeCooldown(serverHash, acceptedUntil);
                // A fresh server rejection starts a new peer-confirmation round for this server.
                activeCooldownQuorum = null;
                lastCooldownQuorumQueryAt = 0L;
            }
        } catch (Exception ignored) { }
    }

    private static Path squadCacheFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("autofarexpull-squad-cache.properties");
    }

    private static synchronized void loadSquadCache() {
        Path file = squadCacheFile();
        if (!Files.exists(file)) return;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Properties p = new Properties(); p.load(reader);
            int count = Math.max(0, Math.min(100, Integer.parseInt(p.getProperty("count", "0"))));
            for (int i = 0; i < count; i++) {
                String prefix = "player." + i + ".";
                String name = p.getProperty(prefix + "name", "");
                if (!name.matches("[A-Za-z0-9_.-]{1,32}")) continue;
                SquadStatusEntry entry = new SquadStatusEntry(name,
                        Float.parseFloat(p.getProperty(prefix + "health", "-1")),
                        Float.parseFloat(p.getProperty(prefix + "maxHealth", "-1")),
                        Math.max(0, Integer.parseInt(p.getProperty(prefix + "totems", "0"))),
                        p.getProperty(prefix + "armor", "UNKNOWN"), p.getProperty(prefix + "pearl", "UNKNOWN"),
                        false, Long.parseLong(p.getProperty(prefix + "updatedAt", "0")));
                SQUAD_LAST_KNOWN.put(name, entry);
            }
        } catch (Exception e) { System.out.println(TAG + "Could not load squad cache: " + e.getMessage()); }
    }

    private static synchronized void saveSquadCache() {
        try {
            List<SquadStatusEntry> entries = SQUAD_LAST_KNOWN.values().stream()
                    .sorted(Comparator.comparingLong(SquadStatusEntry::updatedAt).reversed()).limit(100).toList();
            Properties p = new Properties(); p.setProperty("count", Integer.toString(entries.size()));
            for (int i = 0; i < entries.size(); i++) {
                SquadStatusEntry entry = entries.get(i); String prefix = "player." + i + ".";
                p.setProperty(prefix + "name", entry.name());
                p.setProperty(prefix + "health", Float.toString(entry.health()));
                p.setProperty(prefix + "maxHealth", Float.toString(entry.maxHealth()));
                p.setProperty(prefix + "totems", Integer.toString(entry.totems()));
                p.setProperty(prefix + "armor", entry.armor());
                p.setProperty(prefix + "pearl", entry.pearl());
                p.setProperty(prefix + "updatedAt", Long.toString(entry.updatedAt()));
            }
            Path file = squadCacheFile(); Files.createDirectories(file.getParent());
            try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) { p.store(writer, "AutoFarexPull last known squad status"); }
        } catch (Exception e) { System.out.println(TAG + "Could not save squad cache: " + e.getMessage()); }
    }

    private static Path persistentSettingsFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("autofarexpull-session.properties");
    }

    private static int boundedIntSetting(Properties properties, String key, int fallback, int min, int max) {
        try { return Math.max(min, Math.min(max, Integer.parseInt(properties.getProperty(key, Integer.toString(fallback))))); }
        catch (RuntimeException ignored) { return fallback; }
    }

    private static float boundedFloatSetting(Properties properties, String key, float fallback, float min, float max) {
        try {
            float value = Float.parseFloat(properties.getProperty(key, Float.toString(fallback)));
            return Float.isFinite(value) ? Math.max(min, Math.min(max, value)) : fallback;
        } catch (RuntimeException ignored) { return fallback; }
    }

    private static synchronized void loadPersistentSettings() {
        Properties p = new Properties();
        Path file = persistentSettingsFile();
        try {
            if (Files.exists(file)) try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { p.load(reader); }
            relayBaseUrl = normalizeRelayBase(p.getProperty("relay.url", relayBaseUrl));
            advertisementMessage = p.getProperty("advertisement.message", "");
            advertisementEnabled = Boolean.parseBoolean(p.getProperty("advertisement.enabled", "false"));
            advertisementIntervalValue = Math.max(1, Math.min(100000, Integer.parseInt(p.getProperty("advertisement.interval", "1"))));
            advertisementIntervalUnit = switch (p.getProperty("advertisement.unit", "минуты")) {
                case "секунды", "часы", "дни" -> p.getProperty("advertisement.unit", "минуты");
                default -> "минуты";
            };
            autoHostEnabled = Boolean.parseBoolean(p.getProperty("autoHost", "true"));
            autoResumeClient = Boolean.parseBoolean(p.getProperty("autoResumeClient", "true"));
            reconnectAttempts = Math.max(1, Math.min(100, Integer.parseInt(p.getProperty("reconnect.attempts", "3"))));
            reconnectIntervalMillis = Math.max(1000L, Math.min(315576000000L, Long.parseLong(p.getProperty("reconnect.intervalMillis", "10000"))));
            autoEnabled = Boolean.parseBoolean(p.getProperty("autoRescue", "false"));
            autoRescueNoTotemHp = clampHp(Integer.parseInt(p.getProperty("autoRescue.noTotemHp", "12")));
            autoRescueWithTotemHp = clampHp(Integer.parseInt(p.getProperty("autoRescue.withTotemHp", "9")));
            armorBreakRescueEnabled = Boolean.parseBoolean(p.getProperty("autoRescue.armorBreak", "false"));
            rescueHistoryEnabled = Boolean.parseBoolean(p.getProperty("history.enabled", "true"));
            tacticalHudEnabled = Boolean.parseBoolean(p.getProperty("hud.tactical.enabled", "true"));
            tacticalHudSoundsEnabled = Boolean.parseBoolean(p.getProperty("hud.tactical.sounds", "true"));
            afpSoundsEnabled = Boolean.parseBoolean(p.getProperty("sounds.enabled", "true"));
            soundPullEnabled = Boolean.parseBoolean(p.getProperty("sounds.pull", "true"));
            soundSuccessEnabled = Boolean.parseBoolean(p.getProperty("sounds.success", "true"));
            soundFailureEnabled = Boolean.parseBoolean(p.getProperty("sounds.failure", "true"));
            soundConnectionEnabled = Boolean.parseBoolean(p.getProperty("sounds.connection", "true"));
            soundPanicEnabled = Boolean.parseBoolean(p.getProperty("sounds.panic", "true"));
            soundStasisEnabled = Boolean.parseBoolean(p.getProperty("sounds.stasis", "true"));
            soundUiEnabled = Boolean.parseBoolean(p.getProperty("sounds.ui", "true"));
            soundRecoveryEnabled = Boolean.parseBoolean(p.getProperty("sounds.recovery", "true"));
            afpSoundVolume = boundedFloatSetting(p, "sounds.volume", 0.65f, 0.1f, 1.0f);
            afpSoundPitchMultiplier = boundedFloatSetting(p, "sounds.pitch", 1.0f, 0.5f, 1.5f);
            tacticalHudRefreshMillis = Math.max(1000L, Math.min(10000L, Long.parseLong(p.getProperty("hud.tactical.refreshMillis", "2000"))));
            tacticalHudPosition = Math.max(0, Math.min(3, Integer.parseInt(p.getProperty("hud.tactical.position", "0"))));
            stasisWarningEnabled = Boolean.parseBoolean(p.getProperty("stasis.warning.enabled", "true"));
            stasisWarningRepeatMillis = Math.max(60_000L, Math.min(3_600_000L, Long.parseLong(p.getProperty("stasis.warning.repeatMillis", "60000"))));
            postPullHealingEnabled = Boolean.parseBoolean(p.getProperty("host.postPullHealing", "true"));
            postPullCreativeRefillEnabled = Boolean.parseBoolean(p.getProperty("host.postPullCreativeRefill.v2", "true"));
            creativeCommandHint = p.getProperty("host.command.creative.root");
            creativeCommandHintServerHash = p.getProperty("host.command.creative.serverHash");
            creativeModeCommandHint = p.getProperty("host.command.creative.exact");
            creativeModeCommandHintServerHash = p.getProperty("host.command.creative.exactServerHash");
            survivalCommandHint = p.getProperty("host.command.survival");
            survivalCommandHintServerHash = p.getProperty("host.command.survival.serverHash");
            creativeModePreviouslyObserved = Boolean.parseBoolean(p.getProperty("host.creativePreviouslyObserved", "false"));
            creativeModeKnownServerHash = p.getProperty("host.creativeKnownServerHash");
            postPullCreativeRefillCount = Math.max(1, Math.min(16, Integer.parseInt(p.getProperty("host.postPullCreativeRefillCount", "8"))));
            postPullHealingTimeoutMillis = Math.max(10_000L, Math.min(60_000L, Long.parseLong(p.getProperty("host.postPullHealingTimeoutMillis", "25000"))));
            postPullHealingMaxThrows = Math.max(1, Math.min(16, Integer.parseInt(p.getProperty("host.postPullHealingMaxThrows", "8"))));
            antiAfkReminderEnabled = Boolean.parseBoolean(p.getProperty("host.antiAfkReminder", "false"));
            squadTelemetrySharingEnabled = Boolean.parseBoolean(p.getProperty("privacy.squadTelemetrySharing", "true"));
            antiAfkReminderIntervalMillis = Math.max(300_000L, Math.min(7_200_000L, Long.parseLong(p.getProperty("host.antiAfkReminderIntervalMillis", "900000"))));
            locationWatchdogEnabled = Boolean.parseBoolean(p.getProperty("host.locationWatchdog", "true"));
            homeCooldownSharingEnabled = Boolean.parseBoolean(p.getProperty("recovery.homeCooldownSharing", "true"));
            panicDamageAlertsEnabled = Boolean.parseBoolean(p.getProperty("host.panicDamageAlerts", "true"));
            panicBlockBreakAlertsEnabled = Boolean.parseBoolean(p.getProperty("host.panicBlockBreakAlerts", "true"));
            panicLockdownEnabled = Boolean.parseBoolean(p.getProperty("host.panicLockdown", "true"));
            spyMode = Boolean.parseBoolean(p.getProperty("spyMode", "false"));
            if (Boolean.parseBoolean(p.getProperty("stasis.set", "false"))) {
                localStasis = new BlockPos(Integer.parseInt(p.getProperty("stasis.x", "0")),
                        Integer.parseInt(p.getProperty("stasis.y", "0")),
                        Integer.parseInt(p.getProperty("stasis.z", "0")));
            }
            if (Boolean.parseBoolean(p.getProperty("pearl.last.set", "false"))) {
                try {
                    lastPearlStasisPosition = new Vec3d(
                            Double.parseDouble(p.getProperty("pearl.last.x", "0")),
                            Double.parseDouble(p.getProperty("pearl.last.y", "0")),
                            Double.parseDouble(p.getProperty("pearl.last.z", "0")));
                    lastPearlStasisDimension = p.getProperty("pearl.last.dimension", "unknown");
                    lastPearlStasisServerHash = p.getProperty("pearl.last.serverHash");
                    lastPearlStasisAt = Long.parseLong(p.getProperty("pearl.last.timestamp", "0"));
                } catch (RuntimeException invalidPearlPosition) {
                    lastPearlStasisPosition = null;
                    lastPearlStasisDimension = null;
                    lastPearlStasisServerHash = null;
                    lastPearlStasisAt = 0L;
                }
            }
            preferredRecoveryHome = p.getProperty("home.recovery.name");
            lastConnectedHostName = p.getProperty("discover.last.name");
            lastConnectedRoom = p.getProperty("discover.last.room");
            lastConnectedAddress = p.getProperty("discover.last.address");
            lastConnectedRelayUrl = p.getProperty("discover.last.relay");
            savedRole = p.getProperty("role", "");
            savedHostLogin = p.getProperty("host.login");
            savedHostPassword = p.getProperty("host.password");
            savedHostServer = p.getProperty("host.server");
            savedHostDimension = p.getProperty("host.dimension");
            savedHostX = Double.parseDouble(p.getProperty("host.x", "0"));
            savedHostY = Double.parseDouble(p.getProperty("host.y", "0"));
            savedHostZ = Double.parseDouble(p.getProperty("host.z", "0"));
            savedClientRoom = p.getProperty("client.room");
            savedClientLogin = p.getProperty("client.login");
            savedClientPassword = p.getProperty("client.password");
            savedClientRelay = p.getProperty("client.relay");
            savedClientMode = p.getProperty("client.mode", "RELAY");
            savedClientAddress = p.getProperty("client.address");
            autoReconnectMinecraftEnabled = Boolean.parseBoolean(p.getProperty("minecraft.reconnect.enabled", "true"));
            reconnectStateDetectionEnabled = Boolean.parseBoolean(p.getProperty("minecraft.reconnect.stateDetection", "true"));
            lastMinecraftServerAddress = p.getProperty("minecraft.lastServerAddress");
            lastMinecraftServerName = p.getProperty("minecraft.lastServerName");
            lastTrustedServerAddress = p.getProperty("minecraft.lastTrustedServerAddress");
            lastTrustedDimension = p.getProperty("minecraft.lastTrustedDimension");
            lastTrustedX = boundedIntSetting(p, "minecraft.lastTrustedX", 0, -30_000_000, 30_000_000);
            lastTrustedY = boundedIntSetting(p, "minecraft.lastTrustedY", 0, -2048, 2048);
            lastTrustedZ = boundedIntSetting(p, "minecraft.lastTrustedZ", 0, -30_000_000, 30_000_000);
            if (lastTrustedServerAddress != null && !ServerAddress.isValid(lastTrustedServerAddress)) lastTrustedServerAddress = null;
            if (lastTrustedDimension != null && Identifier.tryParse(lastTrustedDimension) == null) lastTrustedDimension = null;
            if (savedHostPassword != null && savedHostPassword.length() > 128) savedHostPassword = null;
            if (savedClientPassword != null && savedClientPassword.length() > 128) savedClientPassword = null;
        } catch (Exception e) {
            System.out.println(TAG + "Could not load persistent settings: " + e.getMessage());
        }
    }

    private static synchronized void savePersistentSettings() {
        try {
            Properties p = new Properties();
            p.setProperty("relay.url", relayBaseUrl == null ? DEFAULT_RELAY : relayBaseUrl);
            p.setProperty("advertisement.message", advertisementMessage == null ? "" : advertisementMessage);
            p.setProperty("advertisement.enabled", Boolean.toString(advertisementEnabled));
            p.setProperty("advertisement.interval", Integer.toString(advertisementIntervalValue));
            p.setProperty("advertisement.unit", advertisementIntervalUnit);
            p.setProperty("autoHost", Boolean.toString(autoHostEnabled));
            p.setProperty("autoResumeClient", Boolean.toString(autoResumeClient));
            p.setProperty("reconnect.attempts", Integer.toString(reconnectAttempts));
            p.setProperty("reconnect.intervalMillis", Long.toString(reconnectIntervalMillis));
            p.setProperty("autoRescue", Boolean.toString(autoEnabled));
            p.setProperty("autoRescue.noTotemHp", Integer.toString(autoRescueNoTotemHp));
            p.setProperty("autoRescue.withTotemHp", Integer.toString(autoRescueWithTotemHp));
            p.setProperty("autoRescue.armorBreak", Boolean.toString(armorBreakRescueEnabled));
            p.setProperty("history.enabled", Boolean.toString(rescueHistoryEnabled));
            p.setProperty("hud.tactical.enabled", Boolean.toString(tacticalHudEnabled));
            p.setProperty("hud.tactical.sounds", Boolean.toString(tacticalHudSoundsEnabled));
            p.setProperty("sounds.enabled", Boolean.toString(afpSoundsEnabled));
            p.setProperty("sounds.pull", Boolean.toString(soundPullEnabled));
            p.setProperty("sounds.success", Boolean.toString(soundSuccessEnabled));
            p.setProperty("sounds.failure", Boolean.toString(soundFailureEnabled));
            p.setProperty("sounds.connection", Boolean.toString(soundConnectionEnabled));
            p.setProperty("sounds.panic", Boolean.toString(soundPanicEnabled));
            p.setProperty("sounds.stasis", Boolean.toString(soundStasisEnabled));
            p.setProperty("sounds.ui", Boolean.toString(soundUiEnabled));
            p.setProperty("sounds.recovery", Boolean.toString(soundRecoveryEnabled));
            p.setProperty("sounds.volume", Float.toString(afpSoundVolume));
            p.setProperty("sounds.pitch", Float.toString(afpSoundPitchMultiplier));
            p.setProperty("hud.tactical.refreshMillis", Long.toString(tacticalHudRefreshMillis));
            p.setProperty("hud.tactical.position", Integer.toString(tacticalHudPosition));
            p.setProperty("stasis.warning.enabled", Boolean.toString(stasisWarningEnabled));
            p.setProperty("stasis.warning.repeatMillis", Long.toString(stasisWarningRepeatMillis));
            p.setProperty("pearl.last.set", Boolean.toString(lastPearlStasisPosition != null));
            if (lastPearlStasisPosition != null) {
                p.setProperty("pearl.last.x", Double.toString(lastPearlStasisPosition.x));
                p.setProperty("pearl.last.y", Double.toString(lastPearlStasisPosition.y));
                p.setProperty("pearl.last.z", Double.toString(lastPearlStasisPosition.z));
                put(p, "pearl.last.dimension", lastPearlStasisDimension);
                put(p, "pearl.last.serverHash", lastPearlStasisServerHash);
                p.setProperty("pearl.last.timestamp", Long.toString(lastPearlStasisAt));
            }
            p.setProperty("host.postPullHealing", Boolean.toString(postPullHealingEnabled));
            p.setProperty("host.postPullCreativeRefill.v2", Boolean.toString(postPullCreativeRefillEnabled));
            put(p, "host.command.creative.root", creativeCommandHint);
            put(p, "host.command.creative.serverHash", creativeCommandHintServerHash);
            put(p, "host.command.creative.exact", creativeModeCommandHint);
            put(p, "host.command.creative.exactServerHash", creativeModeCommandHintServerHash);
            put(p, "host.command.survival", survivalCommandHint);
            put(p, "host.command.survival.serverHash", survivalCommandHintServerHash);
            p.setProperty("host.creativePreviouslyObserved", Boolean.toString(creativeModePreviouslyObserved));
            put(p, "host.creativeKnownServerHash", creativeModeKnownServerHash);
            p.setProperty("host.postPullCreativeRefillCount", Integer.toString(postPullCreativeRefillCount));
            p.setProperty("host.postPullHealingTimeoutMillis", Long.toString(postPullHealingTimeoutMillis));
            p.setProperty("host.postPullHealingMaxThrows", Integer.toString(postPullHealingMaxThrows));
            p.setProperty("host.antiAfkReminder", Boolean.toString(antiAfkReminderEnabled));
            p.setProperty("privacy.squadTelemetrySharing", Boolean.toString(squadTelemetrySharingEnabled));
            p.setProperty("host.antiAfkReminderIntervalMillis", Long.toString(antiAfkReminderIntervalMillis));
            p.setProperty("host.locationWatchdog", Boolean.toString(locationWatchdogEnabled));
            p.setProperty("recovery.homeCooldownSharing", Boolean.toString(homeCooldownSharingEnabled));
            p.setProperty("host.panicDamageAlerts", Boolean.toString(panicDamageAlertsEnabled));
            p.setProperty("host.panicBlockBreakAlerts", Boolean.toString(panicBlockBreakAlertsEnabled));
            p.setProperty("host.panicLockdown", Boolean.toString(panicLockdownEnabled));
            p.setProperty("spyMode", Boolean.toString(spyMode));
            p.setProperty("stasis.set", Boolean.toString(localStasis != null));
            if (localStasis != null) {
                p.setProperty("stasis.x", Integer.toString(localStasis.getX()));
                p.setProperty("stasis.y", Integer.toString(localStasis.getY()));
                p.setProperty("stasis.z", Integer.toString(localStasis.getZ()));
            }
            put(p, "home.recovery.name", preferredRecoveryHome);
            put(p, "discover.last.name", lastConnectedHostName);
            put(p, "discover.last.room", lastConnectedRoom);
            put(p, "discover.last.address", lastConnectedAddress);
            put(p, "discover.last.relay", lastConnectedRelayUrl);
            p.setProperty("minecraft.reconnect.enabled", Boolean.toString(autoReconnectMinecraftEnabled));
            p.setProperty("minecraft.reconnect.stateDetection", Boolean.toString(reconnectStateDetectionEnabled));
            put(p, "minecraft.lastServerAddress", lastMinecraftServerAddress);
            put(p, "minecraft.lastServerName", lastMinecraftServerName);
            put(p, "minecraft.lastTrustedServerAddress", lastTrustedServerAddress);
            put(p, "minecraft.lastTrustedDimension", lastTrustedDimension);
            p.setProperty("minecraft.lastTrustedX", Integer.toString(lastTrustedX));
            p.setProperty("minecraft.lastTrustedY", Integer.toString(lastTrustedY));
            p.setProperty("minecraft.lastTrustedZ", Integer.toString(lastTrustedZ));
            p.setProperty("role", savedRole == null ? "" : savedRole);
            put(p, "host.login", savedHostLogin); put(p, "host.password", savedHostPassword);
            put(p, "host.server", savedHostServer); put(p, "host.dimension", savedHostDimension);
            p.setProperty("host.x", Double.toString(savedHostX));
            p.setProperty("host.y", Double.toString(savedHostY));
            p.setProperty("host.z", Double.toString(savedHostZ));
            put(p, "client.room", savedClientRoom); put(p, "client.login", savedClientLogin);
            put(p, "client.password", savedClientPassword); put(p, "client.relay", savedClientRelay);
            put(p, "client.mode", savedClientMode); put(p, "client.address", savedClientAddress);
            Path file = persistentSettingsFile();
            Files.createDirectories(file.getParent());
            try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                p.store(writer, "AutoFarexPull local session settings. Contains credentials; do not share this file.");
            }
            try {
                Files.setPosixFilePermissions(file, Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            } catch (UnsupportedOperationException ignored) { }
        } catch (Exception e) {
            feedback("Не удалось сохранить настройки AFP: " + e.getMessage(), "red");
        }
    }

    private static String worldFingerprint(MinecraftClient mc) {
        try {
            if (mc == null || mc.world == null) return "0".repeat(64);
            ServerInfo entry = mc.getCurrentServerEntry();
            String serverIdentity = entry == null || entry.address == null || entry.address.isBlank()
                    ? "singleplayer"
                    : "server:" + entry.address.trim().toLowerCase(Locale.ROOT);
            String dimension = mc.world.getRegistryKey().getValue().toString();
            // A dimension alone is not a world identity: every Overworld would match.
            // Scope discovery to the same Minecraft server address and dimension.
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(("AFP-WORLD-v3|" + serverIdentity + "|" + dimension).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception e) { return "0".repeat(64); }
    }

    private static String formatReconnectInterval() {
        long seconds = Math.max(1L, reconnectIntervalMillis / 1000L);
        if (seconds % 604800L == 0) return (seconds / 604800L) + " нед.";
        if (seconds % 86400L == 0) return (seconds / 86400L) + " дн.";
        if (seconds % 3600L == 0) return (seconds / 3600L) + " ч.";
        if (seconds % 60L == 0) return (seconds / 60L) + " мин.";
        return seconds + " сек.";
    }

    private static int clampHp(int hp) { return Math.max(1, Math.min(20, hp)); }

    private static void put(Properties p, String key, String value) {
        if (value != null) p.setProperty(key, value);
    }

    private static void saveHostWorldProfile(MinecraftClient mc) {
        if (mc == null || mc.player == null || mc.world == null) return;
        ServerInfo entry = mc.getCurrentServerEntry();
        if (entry == null || entry.address == null || entry.address.isBlank()) {
            savedHostServer = null;
            savedHostDimension = null;
            feedback("Автозапуск Host не привязан: это не внешний Minecraft-сервер.", "yellow");
            return;
        }
        savedHostServer = entry.address.trim().toLowerCase(Locale.ROOT);
        savedHostDimension = mc.world.getRegistryKey().getValue().toString();
        savedHostX = mc.player.getX(); savedHostY = mc.player.getY(); savedHostZ = mc.player.getZ();
        feedback("Профиль авто-Host сохранён для " + savedHostServer + " / " + savedHostDimension
                + " около " + mc.player.getBlockPos().toShortString(), "light_purple");
    }

        private static void maybeRestoreSession(MinecraftClient mc) {
        if (mc == null || mc.player == null || mc.world == null) {
            sessionRestoreChecked = false;
            sessionRestoreStartedAt = 0L;
            return;
        }
        if (sessionRestoreChecked) return;
        if ("HOST".equals(savedRole) && autoHostEnabled && savedHostLogin != null && savedHostPassword != null) {
            ServerInfo entry = mc.getCurrentServerEntry();
            if (entry != null && entry.address != null && savedHostServer != null
                    && savedHostServer.equalsIgnoreCase(entry.address.trim().toLowerCase(Locale.ROOT))) {
                sessionRestoreChecked = true;
                if (isAtSavedHostPoint(mc, entry.address)) {
                    feedback("Сервер и исходная точка Host подтверждены. Восстанавливаю Host...", "green");
                    startHost(savedHostPassword, false);
                } else if (hubRouteFinalized && entry.address.equalsIgnoreCase(hubRouteServerAddress)) {
                    feedback("Сервер узнан, но Farex находится вне точки Host. Сначала восстановлю маршрут HUB.", "aqua");
                } else {
                    feedback("Сервер узнан, но точка Host не совпадает. Запускаю запись HUB; Host включится после прибытия.", "yellow");
                }
                return;
            }
            return;
        }
        sessionRestoreChecked = true;
        if ("CLIENT".equals(savedRole) && autoResumeClient && savedClientRoom != null
                && savedClientLogin != null && savedClientPassword != null && savedClientRelay != null) {
            try {
                relayBaseUrl = normalizeRelayBase(savedClientRelay);
                loadRelaySession();
                feedback("Восстанавливаю последнюю Relay-сессию: " + savedClientRoom + "...", "aqua");
                connectRelay(savedClientRoom, savedClientPassword, false);
            } catch (Exception e) {
                feedback("Не удалось восстановить Client-сессию: " + e.getMessage(), "red");
            }
        } else if ("LAN_CLIENT".equals(savedRole) && autoResumeClient && savedClientAddress != null
                && savedClientLogin != null && savedClientPassword != null) {
            feedback("Восстанавливаю последнюю LAN-сессию...", "aqua");
            connect(savedClientAddress, PORT, savedClientPassword, false);
        }
    }

    public static Screen createModMenuScreen(Screen parent) {
        return new RelaySettingsScreen(parent);
    }

    private static long advertisementIntervalMillis() {
        long multiplier = switch (advertisementIntervalUnit) {
            case "секунды" -> 1_000L;
            case "часы" -> 3_600_000L;
            case "дни" -> 86_400_000L;
            default -> 60_000L;
        };
        try { return Math.multiplyExact((long) Math.max(1, advertisementIntervalValue), multiplier); }
        catch (ArithmeticException ignored) { return Long.MAX_VALUE; }
    }

    private static void tickAdvertisement(MinecraftClient mc) {
        if (autobotRecording || autobotPlaybackActive || autobotReturning || !advertisementEnabled || advertisementMessage == null || advertisementMessage.isBlank()) return;
        long now = System.currentTimeMillis();
        if (advertisementNextSendAt == 0L) advertisementNextSendAt = now + advertisementIntervalMillis();
        if (now < advertisementNextSendAt) return;
        // A due advertisement waits while Minecraft is disconnected or reconnecting.
        if (mc == null || mc.player == null || mc.world == null || mc.getNetworkHandler() == null) return;
        String message = advertisementMessage.length() > 256 ? advertisementMessage.substring(0, 256) : advertisementMessage;
        message = message.replace((char) 10, ' ').replace((char) 13, ' ');
        mc.getNetworkHandler().sendChatMessage(message);
        advertisementNextSendAt = now + advertisementIntervalMillis();
    }


    private static final class AutoBotScreen extends Screen {
        private final Screen parent;
        private final List<ButtonWidget> skillButtons = new ArrayList<>();
        private TextFieldWidget nameField;
        private String selectedId;
        private String bindingTarget;
        private final Set<Integer> bindingCaptureKeys = new HashSet<>();
        AutoBotScreen(Screen parent) { super(Text.literal("AutoFarexPull — AutoBot")); this.parent = parent; }
        public void refreshScreen() { clearAndInit(); }

        @Override protected void init() {
            int center = width / 2;
            if (HOST_RUNNING.get()) {
                addDrawableChild(ButtonWidget.builder(Text.literal(autobotRecording ? "Идёт запись..." : autobotReturning ? "Возврат к Anchor..." : "Записать навык"), b -> {
                    if (!autobotRecording && !autobotReturning) beginAutoBotRecording(client, client.getCurrentServerEntry());
                }).dimensions(center - 205, 48, 130, 22).build());
                nameField = new TextFieldWidget(textRenderer, center - 68, 49, 150, 20, Text.literal("Название навыка"));
                nameField.setMaxLength(48); nameField.setPlaceholder(Text.literal("Название навыка")); addDrawableChild(nameField);
                addDrawableChild(ButtonWidget.builder(Text.literal("Сохранить"), b -> finishAutoBotRecording(nameField.getText()))
                        .dimensions(center + 88, 48, 82, 22).build());
                addDrawableChild(ButtonWidget.builder(Text.literal("Отменить запись"), b -> cancelAutoBotRecording("отменено из меню"))
                        .dimensions(center + 176, 48, 112, 22).build());
            }

            int y = HOST_RUNNING.get() ? 86 : 56;
            if (HOST_RUNNING.get()) {
                List<AutoBotSkill> skills; synchronized (AUTOBOT_SKILLS) { skills = new ArrayList<>(AUTOBOT_SKILLS.values()); }
                for (AutoBotSkill skill : skills) {
                    if (y > height - 58) break;
                    addDrawableChild(ButtonWidget.builder(Text.literal(skill.name() + "  [" + skill.actions().size() + " frames]"), b -> {
                        selectedId = skill.id(); feedback("Выбран навык «" + skill.name() + "».", "aqua");
                    }).dimensions(center - 205, y, 250, 20).build());
                    addDrawableChild(ButtonWidget.builder(Text.literal("Удалить"), b -> deleteAutoBotSkill(skill.id()))
                            .dimensions(center + 52, y, 70, 20).build());
                    y += 24;
                }
            } else if (clientSessionAuthenticated && clientConnection != null) {
                List<AutoBotCatalogEntry> skills = AUTOBOT_REMOTE_CATALOG.values().stream().sorted(Comparator.comparing(AutoBotCatalogEntry::name)).toList();
                for (AutoBotCatalogEntry skill : skills) {
                    if (y > height - 58) break;
                    String id = skill.id();
                    boolean subscribed = AUTOBOT_SUBSCRIPTIONS.contains(id);
                    addDrawableChild(ButtonWidget.builder(Text.literal(skill.name()), b -> { selectedId = id; })
                            .dimensions(center - 205, y, 140, 20).build());
                    addDrawableChild(ButtonWidget.builder(Text.literal(subscribed ? "Отписаться" : "Подписаться"), b -> {
                        setAutoBotSubscription(id, !AUTOBOT_SUBSCRIPTIONS.contains(id));
                    }).dimensions(center - 60, y, 85, 20).build());
                    addDrawableChild(ButtonWidget.builder(Text.literal("Назначить бинд"), b -> {
                        selectedId = id; bindingTarget = id; feedback("Нажми одну или несколько клавиш, затем отпусти все для сохранения комбинации. Esc — отмена.", "yellow");
                    }).dimensions(center + 30, y, 100, 20).build());
                    Set<Integer> keySequence = AUTOBOT_BIND_KEY_SEQUENCES.get(id);
                    addDrawableChild(ButtonWidget.builder(Text.literal(formatAutoBotKeySequence(keySequence)), b -> {
                        selectedId = id; bindingTarget = id; feedback("Зажми нужные клавиши одновременно, затем отпусти все — так сохранится комбинация. Esc — отмена.", "yellow");
                    }).dimensions(center + 135, y, 150, 20).build());
                    y += 24;
                }
                addDrawableChild(ButtonWidget.builder(Text.literal("Обновить каталог"), b -> { AUTOBOT_REMOTE_CATALOG.clear(); sendClient("AUTOBOT_CATALOG_GET"); })
                        .dimensions(center - 75, height - 50, 130, 20).build());
            } else {
                addDrawableChild(ButtonWidget.builder(Text.literal("Подключись к Host, чтобы увидеть каталог"), b -> { }).dimensions(center - 145, y, 290, 22).build());
            }
            if (!HOST_RUNNING.get()) {
                addDrawableChild(ButtonWidget.builder(Text.literal("Настройки"), b -> client.setScreen(new AutoBotSettingsScreen(this, "general")))
                        .dimensions(center - 205, height - 50, 120, 20).build());
            } else {
                addDrawableChild(ButtonWidget.builder(Text.literal("Настройки"), b -> client.setScreen(new AutoBotSettingsScreen(this, "general")))
                        .dimensions(center - 205, height - 50, 120, 20).build());
            }
            addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"), b -> client.setScreen(parent))
                    .dimensions(center + 85, height - 50, 120, 20).build());
        }

        @Override public void tick() {
            super.tick();
            if (bindingTarget == null || client.getWindow() == null) return;
            Set<Integer> pressed = readAutoBotPressedKeys(client.getWindow().getHandle());
            if (!pressed.isEmpty()) bindingCaptureKeys.addAll(pressed);
            else if (!bindingCaptureKeys.isEmpty()) {
                assignAutoBotKeySequence(bindingTarget, Set.copyOf(bindingCaptureKeys));
                bindingCaptureKeys.clear(); bindingTarget = null; clearAndInit();
            }
        }

        @Override public boolean keyPressed(KeyInput input) {
            if (bindingTarget != null) {
                if (input.key() == GLFW.GLFW_KEY_ESCAPE) { bindingTarget = null; bindingCaptureKeys.clear(); clearAndInit(); }
                return true;
            }
            return super.keyPressed(input);
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            super.render(context, mouseX, mouseY, delta);
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 20, 0xFFFFFF);
            String role = HOST_RUNNING.get() ? "HOST — библиотека навыков" : clientSessionAuthenticated ? "CLIENT — каталог Host" : "Не подключено";
            context.drawCenteredTextWithShadow(textRenderer, Text.literal(role), width / 2, 34, 0xAAAAAA);
            if (autobotRecording) context.drawCenteredTextWithShadow(textRenderer, Text.literal("● ИДЁТ ЗАПИСЬ — " + autobotRecordingActions.size() + " actions"), width / 2, height - 28, 0xFFFFAA00);
            if (bindingTarget != null) context.drawCenteredTextWithShadow(textRenderer, Text.literal(bindingCaptureKeys.isEmpty() ? "Нажми клавиши и отпусти все для сохранения" : "Комбинация: " + formatAutoBotKeySequence(bindingCaptureKeys) + " — отпусти все"), width / 2, height - 28, 0xFFFFAA00);
        }

        @Override public void close() { client.setScreen(parent); }
    }

    private static final class AutoBotSettingsScreen extends Screen {
        private final Screen parent;
        private final String tab;
        AutoBotSettingsScreen(Screen parent, String tab) {
            super(Text.literal("AutoBot — Настройки"));
            this.parent = parent;
            this.tab = tab;
        }
        @Override protected void init() {
            int center = width / 2;
            addDrawableChild(ButtonWidget.builder(Text.literal("Общие"), b -> client.setScreen(new AutoBotSettingsScreen(parent, "general")))
                    .dimensions(center - 104, 38, 100, 22).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Активация по предмету"), b -> client.setScreen(new AutoBotSettingsScreen(parent, "items")))
                    .dimensions(center + 4, 38, 150, 22).build());
            if ("general".equals(tab)) {
                contextHint = HOST_RUNNING.get()
                        ? "Карточки активации настраиваются на Client и запускают навыки активного Host."
                        : "Комбинации клавиш и подписки хранятся локально. Каталог навыков принадлежит Host.";
            } else {
                addDrawableChild(ButtonWidget.builder(Text.literal(autobotItemActivationEnabled
                        ? "Активация по предмету: ВКЛ" : "Активация по предмету: ВЫКЛ"), b -> {
                    autobotItemActivationEnabled = !autobotItemActivationEnabled;
                    saveAutoBotData();
                    b.setMessage(Text.literal(autobotItemActivationEnabled
                            ? "Активация по предмету: ВКЛ" : "Активация по предмету: ВЫКЛ"));
                }).dimensions(center - 145, 72, 290, 22).build());
                addDrawableChild(ButtonWidget.builder(Text.literal("＋ Создать карточку"), b ->
                        client.setScreen(new AutoBotItemTriggerEditorScreen(this, null)))
                        .dimensions(center - 100, 100, 200, 22).build());
                List<AutoBotItemTrigger> triggers;
                synchronized (AUTOBOT_ITEM_TRIGGERS) { triggers = new ArrayList<>(AUTOBOT_ITEM_TRIGGERS); }
                int y = 132;
                for (int i = 0; i < triggers.size() && y < height - 55; i++) {
                    AutoBotItemTrigger trigger = triggers.get(i);
                    String skillName = AUTOBOT_REMOTE_CATALOG.containsKey(trigger.skillId())
                            ? AUTOBOT_REMOTE_CATALOG.get(trigger.skillId()).name() : trigger.skillId().substring(0, 8);
                    String label = trigger.itemId() + "  →  " + skillName + "  (" + trigger.conditions().size() + " свойств)";
                    addDrawableChild(ButtonWidget.builder(Text.literal(label), b ->
                            client.setScreen(new AutoBotItemTriggerEditorScreen(this, trigger)))
                            .dimensions(center - 190, y, 270, 20).build());
                    addDrawableChild(ButtonWidget.builder(Text.literal("Удалить"), b -> {
                        synchronized (AUTOBOT_ITEM_TRIGGERS) { AUTOBOT_ITEM_TRIGGERS.remove(trigger); }
                        saveAutoBotData();
                        client.setScreen(new AutoBotSettingsScreen(parent, "items"));
                    }).dimensions(center + 84, y, 76, 20).build());
                    y += 24;
                }
                if (triggers.isEmpty()) contextHint = "Карточек пока нет. Создай первую: fishing rod, имя, зачарования и навык.";
                else contextHint = "Используй предмет из карточки, чтобы отправить выбранный навык активному Host.";
            }
            addDrawableChild(ButtonWidget.builder(Text.literal("Назад"), b -> client.setScreen(parent))
                    .dimensions(center - 105, height - 34, 100, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Готово"), b -> client.setScreen(parent))
                    .dimensions(center + 5, height - 34, 100, 20).build());
        }
        private String contextHint = "";
        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            super.render(context, mouseX, mouseY, delta);
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 18, 0xFFFFFF);
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("Настройки AutoBot"), width / 2, 27, 0xFF9EADBF);
            if (!contextHint.isBlank()) context.drawCenteredTextWithShadow(textRenderer, Text.literal(contextHint), width / 2, height - 52, 0xFF9EADBF);
        }
    }

    private static final class AutoBotItemTriggerEditorScreen extends Screen {
        private final Screen parent;
        private final AutoBotItemTrigger original;
        private TextFieldWidget itemField, conditionValueField;
        private String skillId;
        private String pendingType;
        private String itemIdDraft = "minecraft:fishing_rod";
        private final List<AutoBotItemCondition> conditions = new ArrayList<>();
        AutoBotItemTriggerEditorScreen(Screen parent, AutoBotItemTrigger original) {
            super(Text.literal(original == null ? "Новая карточка AutoBot" : "Редактирование карточки"));
            this.parent = parent;
            this.original = original;
            this.skillId = original == null ? "" : original.skillId();
            this.itemIdDraft = original == null ? "minecraft:fishing_rod" : original.itemId();
            if (original != null) conditions.addAll(original.conditions());
        }
        void setPendingProperty(String type) {
            if (itemField != null) itemIdDraft = itemField.getText();
            pendingType = type;
            clearAndInit();
        }
        void setSkill(String id) {
            if (itemField != null) itemIdDraft = itemField.getText();
            skillId = id;
            clearAndInit();
        }
        @Override protected void init() {
            int center = width / 2;
            itemField = new TextFieldWidget(textRenderer, center - 160, 62, 320, 22, Text.literal("ID предмета"));
            itemField.setMaxLength(128);
            itemField.setText(itemIdDraft);
            addDrawableChild(itemField);
            String skillName = AUTOBOT_REMOTE_CATALOG.containsKey(skillId)
                    ? AUTOBOT_REMOTE_CATALOG.get(skillId).name() : (skillId.isBlank() ? "Не выбран" : skillId);
            addDrawableChild(ButtonWidget.builder(Text.literal("Навык: " + skillName), b ->
                    client.setScreen(new AutoBotSkillPickerScreen(this, skillId)))
                    .dimensions(center - 160, 94, 320, 22).build());
            int y = 126;
            for (int i = 0; i < conditions.size() && i < 5; i++) {
                AutoBotItemCondition condition = conditions.get(i);
                String typeName = switch (condition.type()) {
                    case "name" -> "Имя";
                    case "description" -> "Описание";
                    case "enchantment" -> "Зачарование";
                    default -> condition.type();
                };
                addDrawableChild(ButtonWidget.builder(Text.literal(typeName + ": " + condition.value()), b -> { })
                        .dimensions(center - 160, y, 265, 20).build());
                final int index = i;
                addDrawableChild(ButtonWidget.builder(Text.literal("×"), b -> {
                    if (itemField != null) itemIdDraft = itemField.getText();
                    conditions.remove(index); clearAndInit();
                }).dimensions(center + 110, y, 50, 20).build());
                y += 23;
            }
            addDrawableChild(ButtonWidget.builder(Text.literal("＋ Добавить свойство"), b ->
                    client.setScreen(new AutoBotPropertyPickerScreen(this)))
                    .dimensions(center - 160, Math.min(height - 112, y + 3), 150, 22).build());
            if (pendingType != null) {
                conditionValueField = new TextFieldWidget(textRenderer, center - 2, Math.min(height - 112, y + 3), 162, 22, Text.literal("Значение"));
                conditionValueField.setMaxLength(256);
                conditionValueField.setPlaceholder(Text.literal("Значение условия"));
                addDrawableChild(conditionValueField);
                addDrawableChild(ButtonWidget.builder(Text.literal("Добавить"), b -> {
                    String value = conditionValueField.getText().trim();
                    if (itemField != null) itemIdDraft = itemField.getText();
                    if (!value.isBlank() && conditions.size() < 32) conditions.add(new AutoBotItemCondition(pendingType, value));
                    pendingType = null; clearAndInit();
                }).dimensions(center + 164, Math.min(height - 112, y + 3), 76, 22).build());
            }
            addDrawableChild(ButtonWidget.builder(Text.literal("Сохранить карточку"), b -> saveTrigger())
                    .dimensions(center - 160, height - 72, 155, 22).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Отмена"), b -> client.setScreen(parent))
                    .dimensions(center + 5, height - 72, 155, 22).build());
        }
        private void saveTrigger() {
            String itemId = itemField.getText().trim().toLowerCase(Locale.ROOT);
            if (!itemId.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                feedback("Укажи корректный ID предмета, например minecraft:fishing_rod или mod:item.", "red"); return;
            }
            if (!skillId.matches("[a-f0-9]{32}") || !AUTOBOT_SUBSCRIPTIONS.contains(skillId)
                    || !AUTOBOT_REMOTE_CATALOG.containsKey(skillId)) {
                feedback("Выбери навык из подписок активного Host.", "red"); return;
            }
            AutoBotItemTrigger updated = new AutoBotItemTrigger(itemId, skillId, List.copyOf(conditions));
            synchronized (AUTOBOT_ITEM_TRIGGERS) {
                if (original != null) {
                    int index = AUTOBOT_ITEM_TRIGGERS.indexOf(original);
                    if (index >= 0) AUTOBOT_ITEM_TRIGGERS.set(index, updated);
                    else AUTOBOT_ITEM_TRIGGERS.add(updated);
                } else AUTOBOT_ITEM_TRIGGERS.add(updated);
            }
            saveAutoBotData();
            if (parent instanceof AutoBotSettingsScreen settings)
                client.setScreen(new AutoBotSettingsScreen(settings.parent, "items"));
            else client.setScreen(parent);
            feedback("Карточка активации AutoBot сохранена.", "green");
        }
        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            super.render(context, mouseX, mouseY, delta);
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 20, 0xFFFFFF);
            context.drawTextWithShadow(textRenderer, Text.literal("ID предмета / mod:item"), width / 2 - 160, 49, 0xFF9EADBF);
            context.drawTextWithShadow(textRenderer, Text.literal("Свойства проверяются одновременно (AND)."), width / 2 - 160, height - 94, 0xFF9EADBF);
        }
    }

    private static final class AutoBotPropertyPickerScreen extends Screen {
        private final AutoBotItemTriggerEditorScreen parent;
        private TextFieldWidget searchField;
        private String searchQuery = "";
        AutoBotPropertyPickerScreen(AutoBotItemTriggerEditorScreen parent) {
            super(Text.literal("Выбор свойства"));
            this.parent = parent;
        }
        @Override protected void init() {
            int center = width / 2;
            searchField = new TextFieldWidget(textRenderer, center - 150, 48, 300, 22, Text.literal("Поиск свойства"));
            searchField.setPlaceholder(Text.literal("Поиск: имя, описание, зачарование"));
            searchField.setText(searchQuery);
            searchField.setChangedListener(value -> { searchQuery = value; clearAndInit(); });
            addDrawableChild(searchField);
            String query = searchQuery.toLowerCase(Locale.ROOT);
            String[][] choices = {{"name","Имя предмета"},{"description","Описание / Lore"},{"enchantment","Зачарование"}};
            int y = 82;
            for (String[] choice : choices) {
                if (!choice[1].toLowerCase(Locale.ROOT).contains(query)) continue;
                addDrawableChild(ButtonWidget.builder(Text.literal(choice[1]), b -> {
                    parent.setPendingProperty(choice[0]);
                    client.setScreen(parent);
                }).dimensions(center - 150, y, 300, 22).build());
                y += 27;
            }
            addDrawableChild(ButtonWidget.builder(Text.literal("Назад"), b -> client.setScreen(parent))
                    .dimensions(center - 50, height - 32, 100, 20).build());
        }
        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            super.render(context, mouseX, mouseY, delta);
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 20, 0xFFFFFF);
        }
    }

    private static final class AutoBotSkillPickerScreen extends Screen {
        private final AutoBotItemTriggerEditorScreen parent;
        private final String current;
        private TextFieldWidget searchField;
        private String searchQuery = "";
        AutoBotSkillPickerScreen(AutoBotItemTriggerEditorScreen parent, String current) {
            super(Text.literal("Выбор подписанного навыка"));
            this.parent = parent;
            this.current = current;
        }
        @Override protected void init() {
            int center = width / 2;
            searchField = new TextFieldWidget(textRenderer, center - 160, 48, 320, 22, Text.literal("Поиск навыка"));
            searchField.setPlaceholder(Text.literal("Название навыка"));
            searchField.setText(searchQuery);
            searchField.setChangedListener(value -> { searchQuery = value; clearAndInit(); });
            addDrawableChild(searchField);
            String query = searchQuery.toLowerCase(Locale.ROOT);
            int y = 82;
            for (AutoBotCatalogEntry entry : AUTOBOT_REMOTE_CATALOG.values().stream()
                    .filter(e -> AUTOBOT_SUBSCRIPTIONS.contains(e.id()))
                    .sorted(Comparator.comparing(AutoBotCatalogEntry::name)).toList()) {
                if (!entry.name().toLowerCase(Locale.ROOT).contains(query)) continue;
                addDrawableChild(ButtonWidget.builder(Text.literal(entry.name()
                        + (entry.id().equals(current) ? "  ✓" : "")), b -> {
                    parent.setSkill(entry.id());
                    client.setScreen(parent);
                }).dimensions(center - 160, y, 320, 20).build());
                y += 23;
                if (y > height - 45) break;
            }
            addDrawableChild(ButtonWidget.builder(Text.literal("Назад"), b -> client.setScreen(parent))
                    .dimensions(center - 50, height - 32, 100, 20).build());
        }
        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            super.render(context, mouseX, mouseY, delta);
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 20, 0xFFFFFF);
        }
    }

    private static final class AdvertisementScreen extends Screen {
        private final Screen parent;
        private EditBoxWidget messageField;
        private TextFieldWidget intervalField;
        private ButtonWidget unitButton, toggleButton;        private AdvertisementIntervalSlider intervalSlider;
        private String selectedUnit;
        private int selectedInterval;

        AdvertisementScreen(Screen parent) {
            super(Text.literal("AFP Advertisement"));
            this.parent = parent;
            this.selectedUnit = advertisementIntervalUnit;
            this.selectedInterval = Math.max(1, Math.min(100000, advertisementIntervalValue));
        }

        @Override protected void init() {
            int cardWidth = Math.min(500, width - 28);
            int left = (width - cardWidth) / 2;
            int center = width / 2;
            int messageWidth = cardWidth - 32;

            messageField = EditBoxWidget.builder()
                    .x(left + 16).y(76)
                    .placeholder(Text.literal("Напишите сообщение для игрового чата..."))
                    .build(textRenderer, messageWidth, 82, Text.literal("Рекламное сообщение"));
            messageField.setMaxLength(256);
            messageField.setText(advertisementMessage == null ? "" : advertisementMessage);
            messageField.setChangeListener(value -> {
                advertisementMessage = value;
                savePersistentSettings();
            });
            addDrawableChild(messageField);

            intervalField = new TextFieldWidget(textRenderer, left + 16, 222, 104, 22, Text.literal("Количество"));
            intervalField.setMaxLength(6);
            intervalField.setTextPredicate(value -> value.isEmpty() || value.matches("\\d{1,6}"));
            intervalField.setText(Integer.toString(selectedInterval));
            intervalField.setChangedListener(value -> {
                if (!value.matches("\\d{1,6}")) return;
                try {                    int parsed = Integer.parseInt(value);
                    if (parsed < 1 || parsed > 100000) return;
                    selectedInterval = parsed;                    advertisementIntervalValue = parsed;
                    if (intervalSlider != null) intervalSlider.sync(parsed);
                    savePersistentSettings();
                } catch (NumberFormatException ignored) { }
            });
            addDrawableChild(intervalField);

            unitButton = addDrawableChild(ButtonWidget.builder(Text.literal(selectedUnit), button -> {
                selectedUnit = switch (selectedUnit) {
                    case "секунды" -> "минуты";
                    case "минуты" -> "часы";
                    case "часы" -> "дни";
                    default -> "секунды";
                };
                advertisementIntervalUnit = selectedUnit;
                button.setMessage(Text.literal(selectedUnit));
                savePersistentSettings();
            }).dimensions(left + 130, 222, cardWidth - 146, 22).build());
            intervalSlider = new AdvertisementIntervalSlider(left + 16, 258, messageWidth, 20,
                    (selectedInterval - 1) / 99999.0);            addDrawableChild(intervalSlider);
            toggleButton = addDrawableChild(ButtonWidget.builder(advertisementToggleLabel(), button -> {
                advertisementEnabled = !advertisementEnabled;
                advertisementNextSendAt = advertisementEnabled
                        ? System.currentTimeMillis() + advertisementIntervalMillis() : 0L;
                button.setMessage(advertisementToggleLabel());
                savePersistentSettings();
            }).dimensions(center - 112, height - 58, 224, 24).build());

            addDrawableChild(ButtonWidget.builder(Text.literal("Готово"), button -> {
                savePersistentSettings();
                client.setScreen(parent);
            }).dimensions(center - 112, height - 28, 224, 20).build());
        }

        private Text advertisementToggleLabel() {
            return Text.literal(advertisementEnabled ? "●  РЕКЛАМА ВКЛЮЧЕНА" : "○  РЕКЛАМА ВЫКЛЮЧЕНА");
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            int cardWidth = Math.min(500, width - 28);
            int left = (width - cardWidth) / 2;
            int right = left + cardWidth;

            // Calm dark panels and restrained accent lines; widgets are rendered above them.
            context.fill(left, 44, right, 170, 0xD9141B27);
            context.fill(left, 180, right, 294, 0xD9141B27);
            context.fill(left, 44, right, 46, 0xFF55C7B5);
            context.fill(left, 180, right, 182, 0xFF55C7B5);

            super.render(context, mouseX, mouseY, delta);

            context.drawCenteredTextWithShadow(textRenderer, Text.literal("AFP  •  ADVERTISEMENT"), width / 2, 18, 0xFF72E0D0);
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("АВТОМАТИЧЕСКОЕ СООБЩЕНИЕ"), width / 2, 31, 0xFFB8C5D6);

            context.drawTextWithShadow(textRenderer, Text.literal("ТЕКСТ СООБЩЕНИЯ"), left + 16, 55, 0xFFFFFFFF);
            context.drawTextWithShadow(textRenderer, Text.literal("Обычное сообщение в игровой чат"), left + 16, 63, 0xFF9EADBF);
            int messageLength = messageField == null ? 0 : messageField.getText().length();
            int counterColor = messageLength >= 256 ? 0xFFFF6666 : 0xFF8FA3B8;
            context.drawTextWithShadow(textRenderer, Text.literal(messageLength + " / 256"), right - 16 - textRenderer.getWidth(messageLength + " / 256"), 55, counterColor);
            if (messageLength >= 256) {
                context.drawCenteredTextWithShadow(textRenderer,
                        Text.literal("Превышен лимит текста в Minecraft").styled(style -> style.withColor(0xFFFF5555)),
                        width / 2, 162, 0xFFFF5555);
            }

            context.drawTextWithShadow(textRenderer, Text.literal("ИНТЕРВАЛ ОТПРАВКИ"), left + 16, 190, 0xFFFFFFFF);
            context.drawTextWithShadow(textRenderer, Text.literal("Количество"), left + 16, 210, 0xFF9EADBF);
            context.drawTextWithShadow(textRenderer, Text.literal("Единицы времени"), left + 130, 210, 0xFF9EADBF);
            context.drawTextWithShadow(textRenderer, Text.literal("Быстрая настройка"), left + 16, 246, 0xFF9EADBF);
            context.drawTextWithShadow(textRenderer, Text.literal("1 — 100 000"), right - 16 - textRenderer.getWidth("1 — 100 000"), 246, 0xFF71869D);
        }

        @Override public void close() {
            savePersistentSettings();
            client.setScreen(parent);
        }

        private final class AdvertisementIntervalSlider extends SliderWidget {
            AdvertisementIntervalSlider(int x, int y, int width, int height, double value) {
                super(x, y, width, height, Text.literal("Интервал"), value);
                updateMessage();
            }

            void sync(int interval) {
                setValue((Math.max(1, Math.min(100000, interval)) - 1) / 99999.0);
                updateMessage();
            }

            @Override protected void updateMessage() {
                setMessage(Text.literal("Интервал: " + (1 + (int) Math.round(value * 99999))));
            }

            @Override protected void applyValue() {
                selectedInterval = 1 + (int) Math.round(value * 99999);
                advertisementIntervalValue = selectedInterval;
                if (intervalField != null && !intervalField.getText().equals(Integer.toString(selectedInterval))) {
                    intervalField.setText(Integer.toString(selectedInterval));
                }
                savePersistentSettings();
            }
        }
    }

    private static final class RelaySettingsScreen extends Screen {
        private final Screen parent;
        private final String tab;
        private TextFieldWidget relayField;
        private TextFieldWidget reconnectAttemptsField, reconnectIntervalField;
        private String reconnectIntervalUnit = "ч";
        private AttemptsSlider reconnectAttemptsSlider;
        private ReconnectIntervalSlider reconnectIntervalSlider;
        private ButtonWidget reconnectUnitButton;
        private boolean resetArmed;
        private final Map<ClickableWidget, Integer> scrollableControls = new LinkedHashMap<>();
        private int contentScrollOffset;

        RelaySettingsScreen(Screen parent) { this(parent, "general"); }
        RelaySettingsScreen(Screen parent, String tab) {
            super(Text.literal("AutoFarexPull — Настройки"));
            this.parent = parent;
            this.tab = tab;
        }

        @Override protected void init() {
            scrollableControls.clear();
            int center = width / 2;
            addDrawableChild(ButtonWidget.builder(Text.literal("Общие"), b -> openTab("general"))
                    .dimensions(center - 150, 34, 72, 22).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Клиент"), b -> openTab("client"))
                    .dimensions(center - 74, 34, 72, 22).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Хост"), b -> openTab("host"))
                    .dimensions(center + 2, 34, 72, 22).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Звуки"), b -> openTab("sounds"))
                    .dimensions(center + 78, 34, 72, 22).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Восст."), b -> openTab("recovery"))
                    .dimensions(center + 154, 34, 72, 22).build());

            if ("general".equals(tab)) initGeneral(center);
            else if ("client".equals(tab)) initClient(center);
            else if ("host".equals(tab)) initHost(center);
            else if ("recovery".equals(tab)) initRecovery(center);
            else initSounds(center);

            addDrawableChild(ButtonWidget.builder(Text.literal("Сброс вкладки"), button -> {
                if (!resetArmed) {
                    resetArmed = true;
                    button.setMessage(Text.literal("Подтвердить сброс?"));
                    return;
                }
                resetSettingsTab(tab);
                playAfpSound("UI");
                client.setScreen(new RelaySettingsScreen(parent, tab));
            }).dimensions(center - 145, height - 28, 140, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"), button -> client.setScreen(parent))
                    .dimensions(center + 5, height - 28, 140, 20).build());
            applyContentScroll();
        }
        private void resetSettingsTab(String selectedTab) {
            switch (selectedTab) {
                case "general" -> {
                    autoReconnectMinecraftEnabled = true;
                    reconnectAttempts = 3;
                    reconnectIntervalMillis = 10_000L;
                    lastMinecraftReconnectAttemptAt = 0L;
                }
                case "client" -> {
                    autoResumeClient = true;
                    autoEnabled = false;
                    autoRescueNoTotemHp = 12;
                    autoRescueWithTotemHp = 9;
                    armorBreakRescueEnabled = false;
                    squadTelemetrySharingEnabled = true;
                    tacticalHudEnabled = true;
                    tacticalHudSoundsEnabled = true;
                    tacticalHudRefreshMillis = 2_000L;
                    tacticalHudPosition = 0;
                    stasisWarningEnabled = true;
                    stasisWarningRepeatMillis = 60_000L;
                    stasisWarningVisibleUntil = 0L;
                    Arrays.fill(previousArmorPresent, false);
                    Arrays.fill(previousArmorStacks, ItemStack.EMPTY);
                    if (clientSessionAuthenticated) sendClient("SHARE|1");
                }
                case "host" -> {
                    locationWatchdogEnabled = true;
                    locationWatchdogFailures = 0;
                    locationWatchdogNextRecoveryAt = 0L;
                    if (returningToAnchor) abortReturn(client);
                    panicLockdownEnabled = true;
                    panicDamageAlertsEnabled = true;
                    panicBlockBreakAlertsEnabled = true;
                    postPullHealingEnabled = true;
                    postPullCreativeRefillEnabled = true;
                    postPullCreativeRefillCount = 8;
                    postPullHealingTimeoutMillis = 25_000L;
                    postPullHealingMaxThrows = 8;
                    antiAfkReminderEnabled = false;
                    antiAfkReminderIntervalMillis = 900_000L;                    rescueHistoryEnabled = true;
                    autoHostEnabled = true;
                    spyMode = false;
                    spySneakForced = false;
                    if (client != null && client.options != null) client.options.sneakKey.setPressed(false);
                    lastAfkActivityAt = System.currentTimeMillis();
                    lastAfkReminderAt = 0L;
                    afkActivityBaselineReady = false;
                }
                case "recovery" -> {
                    reconnectStateDetectionEnabled = true;

                }
                case "sounds" -> {
                    afpSoundsEnabled = true;
                    soundPullEnabled = true;
                    soundSuccessEnabled = true;
                    soundFailureEnabled = true;
                    soundConnectionEnabled = true;
                    soundPanicEnabled = true;
                    soundStasisEnabled = true;
                    soundUiEnabled = true;
                    soundRecoveryEnabled = true;
                    afpSoundVolume = 0.65f;
                    afpSoundPitchMultiplier = 1.0f;
                }
            }
            savePersistentSettings();
            feedback("Настройки вкладки «" + selectedTab + "» возвращены к значениям по умолчанию.", "green");
        }

        private void openTab(String next) { playAfpSound("UI"); client.setScreen(new RelaySettingsScreen(parent, next)); }

        private <T extends ClickableWidget> T addScrollable(T widget) {
            addDrawableChild(widget);
            scrollableControls.put(widget, widget.getY());
            return widget;
        }

        private int maxContentScroll() {
            int contentBottom = scrollableControls.entrySet().stream()
                    .mapToInt(entry -> entry.getValue() + entry.getKey().getHeight()).max().orElse(0);
            return Math.max(0, contentBottom - (height - 62));
        }

        private void applyContentScroll() {
            contentScrollOffset = Math.max(0, Math.min(contentScrollOffset, maxContentScroll()));
            for (var entry : scrollableControls.entrySet()) {
                ClickableWidget widget = entry.getKey();
                int y = entry.getValue() - contentScrollOffset;
                widget.setY(y);
                boolean visible = y >= 60 && y + widget.getHeight() <= height - 62;
                widget.visible = visible;
                widget.active = visible;
                if (!visible) widget.setFocused(false);
            }
        }

        @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
            if (verticalAmount != 0.0 && !scrollableControls.isEmpty()) {
                int next = Math.max(0, Math.min(maxContentScroll(),
                        contentScrollOffset + (verticalAmount < 0.0 ? 24 : -24)));
                if (next != contentScrollOffset) {
                    contentScrollOffset = next;
                    applyContentScroll();
                    return true;
                }
            }
            return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
        }

        @Override public void close() { client.setScreen(parent); }

        private void initRecovery(int center) {
            addScrollable(ButtonWidget.builder(Text.literal("Определение состояния сервера: " + (reconnectStateDetectionEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                reconnectStateDetectionEnabled = !reconnectStateDetectionEnabled;
                if (!reconnectStateDetectionEnabled) minecraftReconnectState = "CONNECTED";
                button.setMessage(Text.literal("Определение состояния сервера: " + (reconnectStateDetectionEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 66, 290, 20).build());
        }

        private void initSounds(int center) {
            addScrollable(ButtonWidget.builder(Text.literal("Все звуки AFP: " + (afpSoundsEnabled ? "ВКЛ" : "ВЫКЛ")), b -> {
                afpSoundsEnabled = !afpSoundsEnabled; b.setMessage(Text.literal("Все звуки AFP: " + (afpSoundsEnabled ? "ВКЛ" : "ВЫКЛ"))); savePersistentSettings(); playAfpSound("UI");
            }).dimensions(center - 145, 62, 290, 20).build());
            String[] labels = {"Запрос спасения", "Успешное спасение", "Ошибка спасения", "Подключение", "Panic Lockdown", "Предупреждение стазиса", "Интерфейс", "Home Recovery"};
            boolean[] values = {soundPullEnabled, soundSuccessEnabled, soundFailureEnabled, soundConnectionEnabled, soundPanicEnabled, soundStasisEnabled, soundUiEnabled, soundRecoveryEnabled};
            String[] keys = {"pull", "success", "failure", "connection", "panic", "stasis", "ui", "recovery"};
            for (int i = 0; i < labels.length; i++) {
                final int index = i;
                addScrollable(ButtonWidget.builder(Text.literal(labels[i] + ": " + (values[i] ? "ВКЛ" : "ВЫКЛ")), b -> {
                    switch (keys[index]) {
                        case "pull" -> soundPullEnabled = !soundPullEnabled;
                        case "success" -> soundSuccessEnabled = !soundSuccessEnabled;
                        case "failure" -> soundFailureEnabled = !soundFailureEnabled;
                        case "connection" -> soundConnectionEnabled = !soundConnectionEnabled;
                        case "panic" -> soundPanicEnabled = !soundPanicEnabled;
                        case "stasis" -> soundStasisEnabled = !soundStasisEnabled;
                        case "ui" -> soundUiEnabled = !soundUiEnabled;
                        case "recovery" -> soundRecoveryEnabled = !soundRecoveryEnabled;
                    }
                    boolean enabled = switch (keys[index]) {
                        case "pull" -> soundPullEnabled; case "success" -> soundSuccessEnabled; case "failure" -> soundFailureEnabled;
                        case "connection" -> soundConnectionEnabled; case "panic" -> soundPanicEnabled; case "stasis" -> soundStasisEnabled;
                        case "ui" -> soundUiEnabled; default -> soundRecoveryEnabled;
                    };
                    b.setMessage(Text.literal(labels[index] + ": " + (enabled ? "ВКЛ" : "ВЫКЛ")));
                    savePersistentSettings();
                    playAfpSound("UI");
                }).dimensions(center - 145, 86 + i * 22, 290, 20).build());
            }
            addScrollable(ButtonWidget.builder(Text.literal("Громкость AFP: " + Math.round(afpSoundVolume * 100) + "%"), b -> {
                afpSoundVolume = afpSoundVolume >= 0.95f ? 0.25f : afpSoundVolume >= 0.70f ? 1.0f : afpSoundVolume >= 0.45f ? 0.75f : 0.5f;
                b.setMessage(Text.literal("Громкость AFP: " + Math.round(afpSoundVolume * 100) + "%"));
                savePersistentSettings(); playAfpSound("UI");
            }).dimensions(center - 145, 262, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Высота AFP: " + Math.round(afpSoundPitchMultiplier * 100) + "%"), b -> {
                afpSoundPitchMultiplier = afpSoundPitchMultiplier >= 1.45f ? 0.75f : afpSoundPitchMultiplier >= 1.20f ? 1.5f : afpSoundPitchMultiplier >= 0.95f ? 1.25f : 1.0f;
                b.setMessage(Text.literal("Высота AFP: " + Math.round(afpSoundPitchMultiplier * 100) + "%"));
                savePersistentSettings(); playAfpSound("UI");
            }).dimensions(center - 145, 286, 290, 20).build());
        }

        private void initGeneral(int center) {
            relayField = new TextFieldWidget(textRenderer, center - 145, 94, 290, 20, Text.literal("Relay URL"));
            relayField.setMaxLength(200);
            relayField.setText(relayBaseUrl);
            addScrollable(relayField);
            addScrollable(ButtonWidget.builder(Text.literal("Сохранить Relay"), button -> {
                try {
                    relayBaseUrl = normalizeRelayBase(relayField.getText());
                    saveRelayConfig(); loadRelaySession(); savePersistentSettings();
                    RelayHostTransport active = relayHostTransport;
                    if (HOST_RUNNING.get() && active != null) active.close();
                    feedback("[Relay] Адрес сохранён: " + relayBaseUrl, "green");
                } catch (Exception e) { feedback("Некорректный URL. Нужен адрес вида https://server", "red"); }
            }).dimensions(center - 145, 124, 140, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Сбросить"), button -> {
                relayField.setText(DEFAULT_RELAY);
                relayBaseUrl = DEFAULT_RELAY;
                try {
                    saveRelayConfig(); loadRelaySession(); savePersistentSettings();
                    RelayHostTransport active = relayHostTransport;
                    if (HOST_RUNNING.get() && active != null) active.close();
                } catch (Exception e) { feedback("Не удалось сохранить адрес Relay.", "red"); }
            }).dimensions(center + 5, 124, 140, 20).build());

            addScrollable(ButtonWidget.builder(Text.literal("Minecraft Reconnect: " + (autoReconnectMinecraftEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                autoReconnectMinecraftEnabled = !autoReconnectMinecraftEnabled;
                lastMinecraftReconnectAttemptAt = 0L;
                if (autoReconnectMinecraftEnabled) {
                    minecraftReconnectState = "DISCONNECTED";




                    feedback("Minecraft Reconnect возобновлён вручную.", "aqua");
                }
                button.setMessage(Text.literal("Minecraft Reconnect: " + (autoReconnectMinecraftEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 150, 290, 20).build());
            reconnectAttemptsField = new TextFieldWidget(textRenderer, center + 92, 178, 53, 20, Text.literal("Попытки"));
            reconnectAttemptsField.setMaxLength(3);
            reconnectAttemptsField.setText(Integer.toString(reconnectAttempts));
            reconnectAttemptsField.setTextPredicate(v -> v.isEmpty() || (v.matches("\\d{1,3}") && Integer.parseInt(v) <= 100));
            reconnectAttemptsSlider = new AttemptsSlider(center - 145, 178, 225, 20, reconnectAttempts, value -> {
                reconnectAttempts = value;
                if (!reconnectAttemptsField.getText().equals(Integer.toString(value))) reconnectAttemptsField.setText(Integer.toString(value));
                savePersistentSettings();
            });
            reconnectAttemptsField.setChangedListener(v -> {
                if (v.matches("\\d{1,3}") && Integer.parseInt(v) >= 1 && Integer.parseInt(v) <= 100) {
                    reconnectAttempts = Integer.parseInt(v);
                    reconnectAttemptsSlider.setAttempts(reconnectAttempts);
                    savePersistentSettings();
                }
            });
            addScrollable(reconnectAttemptsSlider);
            addScrollable(reconnectAttemptsField);

            long[] units = {1000L, 60000L, 3600000L, 86400000L, 604800000L, 31557600000L};
            String[] unitNames = {"сек", "мин", "ч", "дн", "нед", "лет"};
            int unitIndex = 2;
            if (reconnectIntervalMillis % 31557600000L == 0) unitIndex = 5;
            else if (reconnectIntervalMillis % 604800000L == 0) unitIndex = 4;
            else if (reconnectIntervalMillis % 86400000L == 0) unitIndex = 3;
            else if (reconnectIntervalMillis % 3600000L == 0) unitIndex = 2;
            else if (reconnectIntervalMillis % 60000L == 0) unitIndex = 1;
            else unitIndex = 0;
            reconnectIntervalUnit = unitNames[unitIndex];
            long divisor = units[unitIndex];
            reconnectIntervalField = new TextFieldWidget(textRenderer, center - 145, 230, 120, 20, Text.literal("Интервал"));
            reconnectIntervalField.setMaxLength(10);
            reconnectIntervalField.setText(Long.toString(Math.max(1L, reconnectIntervalMillis / divisor)));
            reconnectIntervalField.setTextPredicate(v -> v.isEmpty() || v.matches("\\d{1,10}"));
            addScrollable(reconnectIntervalField);
            reconnectUnitButton = ButtonWidget.builder(Text.literal(reconnectIntervalUnit), button -> {
                int current = Arrays.asList(unitNames).indexOf(reconnectIntervalUnit);
                reconnectIntervalUnit = unitNames[(current + 1) % unitNames.length];
                button.setMessage(Text.literal(reconnectIntervalUnit));
            }).dimensions(center - 20, 230, 55, 20).build();
            addScrollable(reconnectUnitButton);
            addScrollable(ButtonWidget.builder(Text.literal("Сохранить повторы"), button -> {
                try {
                    int attempts = Integer.parseInt(reconnectAttemptsField.getText());
                    long amount = Long.parseLong(reconnectIntervalField.getText());
                    int selected = Arrays.asList(unitNames).indexOf(reconnectIntervalUnit);
                    long millis = Math.multiplyExact(amount, units[selected]);
                    if (attempts < 1 || attempts > 100 || millis < 1000L || millis > 315576000000L) throw new IllegalArgumentException();
                    reconnectAttempts = attempts;
                    reconnectIntervalMillis = millis;
                    reconnectIntervalSlider.setMillis(millis);
                    savePersistentSettings();
                    feedback("Параметры переподключения сохранены.", "green");
                } catch (Exception e) { feedback("Проверь число попыток (1–100) и интервал (от 1 секунды до 10 лет).", "red"); }
            }).dimensions(center + 45, 230, 100, 20).build());
            reconnectIntervalSlider = new ReconnectIntervalSlider(center - 145, 256, 290, 20, reconnectIntervalMillis, millis -> {
                reconnectIntervalMillis = millis;
                reconnectIntervalUnit = "сек";
                reconnectIntervalField.setText(Long.toString(Math.max(1L, Math.round(millis / 1000.0))));
                reconnectUnitButton.setMessage(Text.literal(reconnectIntervalUnit));
                savePersistentSettings();
            });
            addScrollable(reconnectIntervalSlider);
            addScrollable(ButtonWidget.builder(Text.literal("Сброс"), button -> {
                reconnectAttempts = 3; reconnectIntervalMillis = 10000L;
                reconnectAttemptsField.setText("3"); reconnectAttemptsSlider.setAttempts(3);
                reconnectIntervalUnit = "сек"; reconnectIntervalField.setText("10");
                reconnectUnitButton.setMessage(Text.literal("сек"));
                reconnectIntervalSlider.setMillis(10000L);
                savePersistentSettings();
            }).dimensions(center + 45, 282, 100, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("HELP"), b -> client.setScreen(new HelpInfoScreen(this, false)))
                    .dimensions(center - 55, 306, 110, 20).build());
        }

        private void initClient(int center) {
            addScrollable(ButtonWidget.builder(Text.literal("Делиться данными отряда и стазиса: " + (squadTelemetrySharingEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                squadTelemetrySharingEnabled = !squadTelemetrySharingEnabled;
                button.setMessage(Text.literal("Делиться данными отряда и стазиса: " + (squadTelemetrySharingEnabled ? "ВКЛ" : "ВЫКЛ")));
                if (clientSessionAuthenticated) sendClient("SHARE|" + (squadTelemetrySharingEnabled ? "1" : "0"));
                savePersistentSettings();
            }).dimensions(center - 145, 460, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Тактический HUD: " + (tacticalHudEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                tacticalHudEnabled = !tacticalHudEnabled;
                button.setMessage(Text.literal("Тактический HUD: " + (tacticalHudEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 364, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Звуки смены статуса HUD: " + (tacticalHudSoundsEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                tacticalHudSoundsEnabled = !tacticalHudSoundsEnabled;
                button.setMessage(Text.literal("Звуки смены статуса HUD: " + (tacticalHudSoundsEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 388, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Обновление HUD: " + (tacticalHudRefreshMillis / 1000L) + " сек"), button -> {
                tacticalHudRefreshMillis = switch ((int) (tacticalHudRefreshMillis / 1000L)) { case 1 -> 2_000L; case 2 -> 5_000L; case 5 -> 10_000L; default -> 1_000L; };
                button.setMessage(Text.literal("Обновление HUD: " + (tacticalHudRefreshMillis / 1000L) + " сек"));
                savePersistentSettings();
            }).dimensions(center - 145, 412, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Положение HUD: " + TACTICAL_HUD_POSITION_NAMES[tacticalHudPosition]), button -> {
                tacticalHudPosition = (tacticalHudPosition + 1) % 4;
                button.setMessage(Text.literal("Положение HUD: " + TACTICAL_HUD_POSITION_NAMES[tacticalHudPosition]));
                savePersistentSettings();
            }).dimensions(center - 145, 436, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Предупреждение о стазис-жемчуге: " + (stasisWarningEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                stasisWarningEnabled = !stasisWarningEnabled;
                if (!stasisWarningEnabled) stasisWarningVisibleUntil = 0L;
                button.setMessage(Text.literal("Предупреждение о стазис-жемчуге: " + (stasisWarningEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 316, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Повтор предупреждения: " + (stasisWarningRepeatMillis / 60000L) + " мин"), button -> {
                stasisWarningRepeatMillis = switch ((int) (stasisWarningRepeatMillis / 60000L)) {
                    case 1 -> 2L * 60_000L;
                    case 2 -> 5L * 60_000L;
                    case 5 -> 10L * 60_000L;
                    default -> 60_000L;
                };
                button.setMessage(Text.literal("Повтор предупреждения: " + (stasisWarningRepeatMillis / 60000L) + " мин"));
                savePersistentSettings();
            }).dimensions(center - 145, 340, 290, 20).build());
            addScrollable(ButtonWidget.builder(autoClientLabel(), button -> {
                autoResumeClient = !autoResumeClient; button.setMessage(autoClientLabel());
                if (autoResumeClient) sessionRestoreChecked = false;
                savePersistentSettings();
            }).dimensions(center - 145, 62, 290, 20).build());
            addScrollable(ButtonWidget.builder(autoRescueLabel(), button -> {
                autoEnabled = !autoEnabled; button.setMessage(autoRescueLabel());
                savePersistentSettings();
            }).dimensions(center - 145, 88, 290, 20).build());

            addHpSetting(center, 124, false);
            addHpSetting(center, 214, true);

            addScrollable(ButtonWidget.builder(armorBreakLabel(), button -> {
                armorBreakRescueEnabled = !armorBreakRescueEnabled;
                button.setMessage(armorBreakLabel());
                Arrays.fill(previousArmorPresent, false);
                Arrays.fill(previousArmorStacks, ItemStack.EMPTY);
                savePersistentSettings();
            }).dimensions(center - 145, 290, 290, 20).build());
        }

        private void addHpSetting(int center, int y, boolean withTotem) {
            int value = withTotem ? autoRescueWithTotemHp : autoRescueNoTotemHp;
            TextFieldWidget valueField = new TextFieldWidget(textRenderer, center - 145, y + 17, 54, 20, Text.literal("HP"));
            valueField.setMaxLength(2);
            valueField.setTextPredicate(text -> text.isEmpty() || (text.matches("\\d{1,2}") && Integer.parseInt(text) >= 1 && Integer.parseInt(text) <= 20));
            valueField.setText(Integer.toString(value));
            HpSlider slider = new HpSlider(center - 82, y + 17, 154, 20, value, withTotem ? "С тотемом" : "Без тотема", hp -> {
                if (withTotem) autoRescueWithTotemHp = hp; else autoRescueNoTotemHp = hp;
                if (!valueField.getText().equals(Integer.toString(hp))) valueField.setText(Integer.toString(hp));
                savePersistentSettings();
            });
            valueField.setChangedListener(text -> {
                if (text.matches("\\d{1,2}")) {
                    int parsed = Integer.parseInt(text);
                    if (parsed >= 1 && parsed <= 20) {
                        if (withTotem) autoRescueWithTotemHp = parsed; else autoRescueNoTotemHp = parsed;
                        slider.setHp(parsed);
                        savePersistentSettings();
                    }
                }
            });
            addScrollable(valueField);
            addScrollable(slider);
            addScrollable(ButtonWidget.builder(Text.literal("Сбросить"), button -> {
                int reset = withTotem ? 9 : 12;
                if (withTotem) autoRescueWithTotemHp = reset; else autoRescueNoTotemHp = reset;
                valueField.setText(Integer.toString(reset));
                slider.setHp(reset);
                savePersistentSettings();
            }).dimensions(center + 82, y + 17, 63, 20).build());
        }

        private Text autoClientLabel() { return Text.literal("Автовосстановление Client: " + (autoResumeClient ? "ВКЛ" : "ВЫКЛ")); }
        private Text autoRescueLabel() { return Text.literal("Автоспасение по здоровью: " + (autoEnabled ? "ВКЛ" : "ВЫКЛ")); }
        private Text armorBreakLabel() { return Text.literal("Спасение при поломке брони: " + (armorBreakRescueEnabled ? "ВКЛ" : "ВЫКЛ")); }
        private Text autoHostLabel() { return Text.literal("Авто-Host при совпадении мира: " + (autoHostEnabled ? "ВКЛ" : "ВЫКЛ")); }
        private Text spyModeLabel() { return Text.literal("SpyMode (удержание Shift): " + (spyMode ? "ВКЛ" : "ВЫКЛ")); }

        private void initHost(int center) {
            addScrollable(ButtonWidget.builder(Text.literal("Location Watchdog: " + (locationWatchdogEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                locationWatchdogEnabled = !locationWatchdogEnabled; button.setMessage(Text.literal("Location Watchdog: " + (locationWatchdogEnabled ? "ВКЛ" : "ВЫКЛ")));
                if (!locationWatchdogEnabled) abortReturn(client);
                savePersistentSettings();
            }).dimensions(center - 145, 90, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Panic Lockdown: " + (panicLockdownEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                panicLockdownEnabled = !panicLockdownEnabled; button.setMessage(Text.literal("Panic Lockdown: " + (panicLockdownEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 114, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Creative-пополнение зелий: " + (postPullCreativeRefillEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                postPullCreativeRefillEnabled = !postPullCreativeRefillEnabled;
                button.setMessage(Text.literal("Creative-пополнение зелий: " + (postPullCreativeRefillEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 306, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Размер партии лечебных зелий: " + postPullCreativeRefillCount), button -> {
                postPullCreativeRefillCount = switch (postPullCreativeRefillCount) { case 4 -> 8; case 8 -> 16; default -> 4; };
                button.setMessage(Text.literal("Размер партии лечебных зелий: " + postPullCreativeRefillCount));
                savePersistentSettings();
            }).dimensions(center - 145, 330, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Таймаут без прогресса HP: " + (postPullHealingTimeoutMillis / 1000L) + " сек"), button -> {
                postPullHealingTimeoutMillis = switch ((int) (postPullHealingTimeoutMillis / 1000L)) { case 15 -> 25_000L; case 25 -> 40_000L; default -> 15_000L; };
                button.setMessage(Text.literal("Таймаут без прогресса HP: " + (postPullHealingTimeoutMillis / 1000L) + " сек"));
                savePersistentSettings();
            }).dimensions(center - 145, 378, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Бросков до пополнения: " + postPullHealingMaxThrows), button -> {
                postPullHealingMaxThrows = switch (postPullHealingMaxThrows) { case 4 -> 8; case 8 -> 12; default -> 4; };
                button.setMessage(Text.literal("Бросков до пополнения: " + postPullHealingMaxThrows));
                savePersistentSettings();
            }).dimensions(center - 145, 402, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Общий cooldown /home: " + (homeCooldownSharingEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                homeCooldownSharingEnabled = !homeCooldownSharingEnabled;
                button.setMessage(Text.literal("Общий cooldown /home: " + (homeCooldownSharingEnabled ? "ВКЛ" : "ВЫКЛ")));
                if (!homeCooldownSharingEnabled) activeCooldownQuorum = null;
                savePersistentSettings();
            }).dimensions(center - 145, 426, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Anti-AFK напоминания: " + (antiAfkReminderEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                antiAfkReminderEnabled = !antiAfkReminderEnabled;
                lastAfkActivityAt = System.currentTimeMillis(); lastAfkReminderAt = 0L; afkActivityBaselineReady = false;
                button.setMessage(Text.literal("Anti-AFK напоминания: " + (antiAfkReminderEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 258, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Порог Anti-AFK: " + (antiAfkReminderIntervalMillis / 60000L) + " мин"), button -> {
                antiAfkReminderIntervalMillis = switch ((int) (antiAfkReminderIntervalMillis / 60000L)) { case 5 -> 10 * 60_000L; case 10 -> 15 * 60_000L; case 15 -> 30 * 60_000L; default -> 5 * 60_000L; };
                button.setMessage(Text.literal("Порог Anti-AFK: " + (antiAfkReminderIntervalMillis / 60000L) + " мин"));
                savePersistentSettings();
            }).dimensions(center - 145, 282, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Лечение после спасения: " + (postPullHealingEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                postPullHealingEnabled = !postPullHealingEnabled;
                button.setMessage(Text.literal("Лечение после спасения: " + (postPullHealingEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 234, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("История спасений: " + (rescueHistoryEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                rescueHistoryEnabled = !rescueHistoryEnabled; button.setMessage(Text.literal("История спасений: " + (rescueHistoryEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 162, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Оповещение об уроне Host: " + (panicDamageAlertsEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                panicDamageAlertsEnabled = !panicDamageAlertsEnabled; button.setMessage(Text.literal("Оповещение об уроне Host: " + (panicDamageAlertsEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 138, 290, 20).build());
            addScrollable(ButtonWidget.builder(Text.literal("Оповещение о сломанных блоках: " + (panicBlockBreakAlertsEnabled ? "ВКЛ" : "ВЫКЛ")), button -> {
                panicBlockBreakAlertsEnabled = !panicBlockBreakAlertsEnabled;
                button.setMessage(Text.literal("Оповещение о сломанных блоках: " + (panicBlockBreakAlertsEnabled ? "ВКЛ" : "ВЫКЛ")));
                savePersistentSettings();
            }).dimensions(center - 145, 354, 290, 20).build());
            addScrollable(ButtonWidget.builder(autoHostLabel(), button -> {
                autoHostEnabled = !autoHostEnabled; button.setMessage(autoHostLabel());
                if (autoHostEnabled) sessionRestoreChecked = false;
                savePersistentSettings();
            }).dimensions(center - 145, 186, 290, 20).build());
            addScrollable(ButtonWidget.builder(spyModeLabel(), button -> {
                spyMode = !spyMode; button.setMessage(spyModeLabel());
                savePersistentSettings();
            }).dimensions(center - 145, 210, 290, 20).build());
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            super.render(context, mouseX, mouseY, delta);
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 12, 0xFFFFFFFF);
            if (maxContentScroll() > 0) context.drawTextWithShadow(textRenderer,
                    Text.literal("Прокрутка: колесо мыши"), 12, height - 48, 0xFFAAAAAA);
            if ("general".equals(tab)) {
                drawContentText(context, Text.literal("Relay-сервер для поиска и интернет-комнат:"), width / 2 - 145, 78, 0xFFFFFFFF);
                String visibleRoom = HOST_RUNNING.get()
                        ? (hostRelayRoom == null ? relayRoomCode : hostRelayRoom)
                        : ("CLIENT".equals(savedRole) ? savedClientRoom : relayRoomCode);
                String connectionState = HOST_RUNNING.get()
                        ? (relayHostTransport == null ? "Host: reconnecting" : "Host: online")
                        : (clientConnection != null ? "Client: connected / waiting if Host offline" : "offline");
                // Keep the room/connection status below the reconnect controls.
                drawContentCenteredText(context,
                        Text.literal("Комната: " + (visibleRoom == null ? "ещё не создана" : visibleRoom) + " | " + connectionState),
                        width / 2, 334, 0xFFFFFFFF);
                drawContentCenteredText(context,
                        Text.literal("Локальные настройки хранятся в config игрового экземпляра."),
                        width / 2, 202, 0xFFFFFFFF);
            } else if ("client".equals(tab)) {
                drawContentText(context, Text.literal("Спасение, если тотема нет в инвентаре"), width / 2 - 145, 124, 0xFFFFFFFF);
                drawHpSummary(context, width / 2 - 145, 166, "Без тотема: ", autoRescueNoTotemHp);
                drawContentText(context, Text.literal("Спасение, если тотем есть в инвентаре"), width / 2 - 145, 214, 0xFFFFFFFF);
                drawHpSummary(context, width / 2 - 145, 256, "С тотемом в инвентаре: ", autoRescueWithTotemHp);
                drawContentText(context, Text.literal("Значение можно ввести вручную; диапазон 1–20 HP."), width / 2 - 145, 274, 0xFF888888);
            } else if ("host".equals(tab)) {
                // This heading belongs only to the Host page, not Sounds/Voice/Recovery.
                drawContentCenteredText(context,
                        Text.literal("Настройки поведения экземпляра AFP в роли Host"),
                        width / 2, 66, 0xFFFFFFFF);
            }
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("Точка спасения: " + (localStasis == null ? "не задана" : localStasis.toShortString())),
                    width / 2, height - 48, 0xFFAAAAAA);
        }

        private void drawContentText(DrawContext context, Text text, int x, int baseY, int color) {
            int y = baseY - contentScrollOffset;
            if (y >= 60 && y < height - 62) context.drawTextWithShadow(textRenderer, text, x, y, color);
        }

        private void drawContentCenteredText(DrawContext context, Text text, int centerX, int baseY, int color) {
            int y = baseY - contentScrollOffset;
            if (y >= 60 && y < height - 62) context.drawCenteredTextWithShadow(textRenderer, text, centerX, y, color);
        }

        private void drawHpSummary(DrawContext context, int x, int y, String prefix, int hp) {
            String hearts = (hp % 2 == 0) ? Integer.toString(hp / 2) : (hp / 2) + ".5";
            int scrolledY = y - contentScrollOffset;
            if (scrolledY >= 60 && scrolledY < height - 62)
                context.drawTextWithShadow(textRenderer, Text.literal(prefix + hp + " HP = ~" + hearts + " сердец"), x, scrolledY, 0xFFFFAA55);
        }

        private static final class HpSlider extends SliderWidget {
            private final java.util.function.IntConsumer consumer;
            private final String heading;
            HpSlider(int x, int y, int width, int height, int hp, String heading, java.util.function.IntConsumer consumer) {
                super(x, y, width, height, Text.literal(heading + ": " + hp + " HP"), (clampHp(hp) - 1) / 19.0);
                this.consumer = consumer;
                this.heading = heading;
                updateMessage();
            }
            protected void updateMessage() { setMessage(Text.literal(heading + ": " + getHp() + " HP")); }
            protected void applyValue() { consumer.accept(getHp()); }
            private int getHp() { return clampHp(1 + (int)Math.round(value * 19.0)); }
            void setHp(int hp) { setValue((clampHp(hp) - 1) / 19.0); updateMessage(); }
        }
        private static final class AttemptsSlider extends SliderWidget {
            private final java.util.function.IntConsumer consumer;
            AttemptsSlider(int x, int y, int width, int height, int attempts, java.util.function.IntConsumer consumer) {
                super(x, y, width, height, Text.literal(attempts + " попыток"), (Math.max(1, Math.min(100, attempts)) - 1) / 99.0);
                this.consumer = consumer; updateMessage();
            }
            private int getAttempts() { return Math.max(1, Math.min(100, 1 + (int)Math.round(value * 99.0))); }
            protected void updateMessage() { setMessage(Text.literal("Попытки: " + getAttempts())); }
            protected void applyValue() { consumer.accept(getAttempts()); }
            void setAttempts(int attempts) { setValue((Math.max(1, Math.min(100, attempts)) - 1) / 99.0); updateMessage(); }
        }
        private static final class ReconnectIntervalSlider extends SliderWidget {
            private static final long MIN = 1000L;
            private static final long MAX = 315576000000L;
            private final java.util.function.LongConsumer consumer;
            ReconnectIntervalSlider(int x, int y, int width, int height, long millis, java.util.function.LongConsumer consumer) {
                super(x, y, width, height, Text.literal("Интервал: " + formatReconnectInterval()), toValue(millis));
                this.consumer = consumer; updateMessage();
            }
            private static double toValue(long millis) {
                double clamped = Math.max(MIN, Math.min(MAX, millis));
                return (Math.log(clamped) - Math.log(MIN)) / (Math.log(MAX) - Math.log(MIN));
            }
            private long getMillis() {
                double valueMillis = Math.exp(Math.log(MIN) + value * (Math.log(MAX) - Math.log(MIN)));
                return Math.max(MIN, Math.min(MAX, Math.round(valueMillis / 1000.0) * 1000L));
            }
            protected void updateMessage() { setMessage(Text.literal("Интервал: " + formatDuration(getMillis()))); }
            protected void applyValue() { consumer.accept(getMillis()); }
            void setMillis(long millis) { setValue(toValue(millis)); updateMessage(); }
            private static String formatDuration(long millis) {
                long seconds = millis / 1000L;
                if (seconds % 31557600L == 0) return (seconds / 31557600L) + " лет";
                if (seconds % 604800L == 0) return (seconds / 604800L) + " нед.";
                if (seconds % 86400L == 0) return (seconds / 86400L) + " дн.";
                if (seconds % 3600L == 0) return (seconds / 3600L) + " ч.";
                if (seconds % 60L == 0) return (seconds / 60L) + " мин.";
                return seconds + " сек.";
            }
        }
    }

    private static final class SquadStatusScreen extends Screen {
        private final Screen parent;
        private TextFieldWidget search;
        private int scroll;
        private long lastRefreshAt;
        private final List<PlayerHistoryHitbox> historyHitboxes = new ArrayList<>();

        SquadStatusScreen(Screen parent) {
            super(Text.literal("AFP — Состав команды"));
            this.parent = parent;
        }

        @Override public void tick() {
            super.tick();
            long now = System.currentTimeMillis();
            if (now - lastRefreshAt < 1000L) return;
            lastRefreshAt = now;
            if (HOST_RUNNING.get()) refreshLocalSquadView();
            else if (clientSessionAuthenticated && clientConnection != null
                    && tacticalLastStatusAt > 0L && now - tacticalLastStatusAt <= tacticalHudOfflineTimeoutMillis())
                sendClient("PLAYERSINFO");
        }

        @Override protected void init() {
            search = new TextFieldWidget(textRenderer, 20, 38, Math.max(100, width - 40), 20, Text.literal("Поиск игрока"));
            search.setMaxLength(32);
            addDrawableChild(search);
            addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"), b -> client.setScreen(parent))
                    .dimensions(width / 2 - 60, height - 28, 120, 20).build());
        }

        private List<SquadStatusEntry> filteredEntries() {
            String query = search == null ? "" : search.getText().trim().toLowerCase(Locale.ROOT);
            long now = System.currentTimeMillis();
            return SQUAD_VIEW.values().stream()
                    .filter(entry -> query.isEmpty() || entry.name().toLowerCase(Locale.ROOT).contains(query))
                    .map(entry -> !entry.online() && "Сломана".equals(entry.armor()) && now - entry.updatedAt() >= 180_000L
                            ? new SquadStatusEntry(entry.name(), entry.health(), entry.maxHealth(), entry.totems(), "UNKNOWN", entry.pearl(), false, entry.updatedAt())
                            : entry)
                    .sorted(Comparator.comparing(SquadStatusEntry::online).reversed().thenComparing(SquadStatusEntry::name, String.CASE_INSENSITIVE_ORDER))
                    .toList();
        }

        private static int armorColor(String armor) {
            return switch (armor) {
                case "Отлично" -> 0xFF55FF55;
                case "В норме" -> 0xFFFFFF55;
                case "С повреждениями" -> 0xFFFFAA00;
                case "Плохо" -> 0xFFFF5555;
                case "Сломана" -> 0xFFAA0000;
                case "Нету" -> 0xFFFFFFFF;
                default -> 0xFFAAAAAA;
            };
        }

        private static String pearlLabel(String pearl) {
            return switch (pearl) {
                case "READY" -> "READY";
                case "EMPTY" -> "EMPTY";
                default -> "UNKNOWN";
            };
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            super.render(context, mouseX, mouseY, delta);
            List<SquadStatusEntry> entries = filteredEntries();
            long online = entries.stream().filter(SquadStatusEntry::online).count();
            long offline = entries.size() - online;
            int maxCards = Math.max(1, (height - 190) / 78);
            scroll = Math.max(0, Math.min(scroll, Math.max(0, entries.size() - maxCards)));
            historyHitboxes.clear();
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 12, 0xFFFFFFFF);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal("ONLINE: " + online + "    OFFLINE: " + offline + "    •    Поиск и прокрутка"),
                    width / 2, 66, 0xFF55FFFF);
            int y = 82;
            int end = Math.min(entries.size(), scroll + maxCards);
            Boolean previousOnline = null;
            for (int i = scroll; i < end; i++) {
                SquadStatusEntry entry = entries.get(i);
                if (previousOnline == null || previousOnline != entry.online()) {
                    String sectionTitle = entry.online() ? "ONLINE — В СЕТИ" : "OFFLINE — ПОСЛЕДНИЕ ДАННЫЕ";
                    context.drawTextWithShadow(textRenderer, Text.literal(sectionTitle),
                            22, y, entry.online() ? 0xFF55FF55 : 0xFFAAAAAA);
                    y += 16;
                }
                previousOnline = entry.online();
                int left = 20, right = width - 20;
                context.fill(left, y, right, y + 72, entry.online() ? 0xAA202C32 : 0xAA292929);
                var network = client == null ? null : client.getNetworkHandler();
                var playerEntry = entry.online() && network != null ? network.getPlayerListEntry(entry.name()) : null;
                if (playerEntry != null) PlayerSkinDrawer.draw(context, playerEntry.getSkinTextures(), left + 8, y + 7, 24);
                else context.drawItem(new ItemStack(Items.PLAYER_HEAD), left + 8, y + 12);
                context.drawTextWithShadow(textRenderer, Text.literal(entry.name()), left + 34, y + 5, 0xFFFFFFFF);
                String state = entry.online() ? "ONLINE" : "OFFLINE • последние данные";
                context.drawTextWithShadow(textRenderer, Text.literal(state), right - textRenderer.getWidth(state) - 8, y + 5,
                        entry.online() ? 0xFF55FF55 : 0xFFAAAAAA);
                String hp = entry.health() >= 0.0f && entry.maxHealth() > 0.0f
                        ? String.format(Locale.ROOT, "HP %.1f/%.1f", entry.health(), entry.maxHealth()) : "HP UNKNOWN";
                String totems = entry.health() >= 0.0f ? "Тотемы: " + entry.totems() : "Тотемы: UNKNOWN";
                context.drawTextWithShadow(textRenderer, Text.literal(hp + "  •  " + totems), left + 34, y + 19, 0xFFDDDDDD);
                context.drawTextWithShadow(textRenderer, Text.literal("Броня: " + entry.armor()), left + 34, y + 32, armorColor(entry.armor()));
                String pearl = "Стазис: " + pearlLabel(entry.pearl());
                context.drawTextWithShadow(textRenderer, Text.literal(pearl), right - textRenderer.getWidth(pearl) - 8, y + 32,
                        "READY".equals(entry.pearl()) ? 0xFF55FF55 : "EMPTY".equals(entry.pearl()) ? 0xFFFF5555 : 0xFFAAAAAA);
                int buttonLeft = left + 34, buttonTop = y + 49, buttonRight = Math.min(right - 8, buttonLeft + 188);
                context.fill(buttonLeft, buttonTop, buttonRight, buttonTop + 18, 0xFF344C59);
                context.drawCenteredTextWithShadow(textRenderer, Text.literal("Смотреть историю спасений"),
                        (buttonLeft + buttonRight) / 2, buttonTop + 5, 0xFFFFFFFF);
                historyHitboxes.add(new PlayerHistoryHitbox(buttonLeft, buttonTop, buttonRight, buttonTop + 18, entry.name()));
                y += 78;
            }
            if (entries.isEmpty()) context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal(search != null && !search.getText().isBlank() ? "Ничего не найдено." : "Ожидаю данные от Host..."),
                    width / 2, 120, 0xFFAAAAAA);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal(entries.isEmpty() ? "0 игроков" : (scroll + 1) + "–" + end + " / " + entries.size()),
                    width / 2, height - 52, 0xFFAAAAAA);
        }

        @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
            int maxCards = Math.max(1, (height - 190) / 78);
            int count = filteredEntries().size();
            scroll = Math.max(0, Math.min(Math.max(0, count - maxCards), scroll + (verticalAmount < 0 ? 1 : -1)));
            return true;
        }

        @Override public boolean mouseClicked(Click click, boolean doubled) {
            double mouseX = click.x();
            double mouseY = click.y();
            if (click.button() == 0) for (PlayerHistoryHitbox hitbox : historyHitboxes) {
                if (mouseX >= hitbox.left() && mouseX <= hitbox.right()
                        && mouseY >= hitbox.top() && mouseY <= hitbox.bottom()) {
                    client.setScreen(new RescueHistoryScreen(this, hitbox.player()));
                    return true;
                }
            }
            return super.mouseClicked(click, doubled);
        }

        @Override public void close() { client.setScreen(parent); }
    }

    private static final class RescueHistoryScreen extends Screen {
        private final Screen parent;
        private final String playerFilter;
        private TextFieldWidget search;
        private final List<RescueHistoryEntry> entries = new ArrayList<>();
        private int scroll;
        private long lastRefreshAt;

        RescueHistoryScreen(Screen parent) { this(parent, null); }

        RescueHistoryScreen(Screen parent, String playerFilter) {
            super(Text.literal(playerFilter == null ? "AFP — История спасений" : "AFP — История спасений: " + playerFilter));
            this.parent = parent;
            this.playerFilter = playerFilter;
            reloadEntries();
        }

        private void reloadEntries() {
            entries.clear();
            Path file = rescueHistoryFile();
            if (!Files.exists(file)) return;
            try {
                for (String row : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    try { entries.add(RescueHistoryEntry.parse(row)); }
                    catch (RuntimeException ignored) { }
                }
                entries.sort(Comparator.comparingLong(RescueHistoryEntry::timestamp).reversed());
            } catch (Exception e) { feedback("Не удалось прочитать историю: " + e.getMessage(), "red"); }
        }

        @Override protected void init() {
            search = new TextFieldWidget(textRenderer, 18, 36, Math.max(100, width - 36), 20, Text.literal("Поиск по игроку, причине или координатам"));
            search.setMaxLength(80);
            addDrawableChild(search);
            addDrawableChild(ButtonWidget.builder(Text.literal("Экспорт"), b -> exportRescueHistory())
                    .dimensions(width / 2 - 154, height - 28, 96, 20).build());
            if (HOST_RUNNING.get()) addDrawableChild(ButtonWidget.builder(Text.literal("Очистить"), b -> {
                clearRescueHistory(); reloadEntries(); scroll = 0;
            }).dimensions(width / 2 - 50, height - 28, 96, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"), b -> client.setScreen(parent))
                    .dimensions(width / 2 + (HOST_RUNNING.get() ? 54 : -50), height - 28, 100, 20).build());
            requestSharedRescueHistory();
            lastRefreshAt = System.currentTimeMillis();
        }

        @Override public void tick() {
            super.tick();
            long now = System.currentTimeMillis();
            if (HOST_RUNNING.get() && now - lastRefreshAt >= 2000L) {
                lastRefreshAt = now;
                reloadEntries();
            } else if (!HOST_RUNNING.get() && clientSessionAuthenticated && clientConnection != null
                    && now - lastRefreshAt >= 5000L) {
                lastRefreshAt = now;
                requestSharedRescueHistory();
            }
        }

        private List<RescueHistoryEntry> filteredEntries() {
            String query = search == null ? "" : search.getText().trim().toLowerCase(Locale.ROOT);
            return entries.stream()
                    .filter(entry -> playerFilter == null || entry.owner().equalsIgnoreCase(playerFilter))
                    .filter(entry -> query.isEmpty() || (entry.owner() + " " + entry.trigger() + " " + entry.outcome()
                            + " " + entry.dimension() + " " + entry.rescuedPosition() + " " + entry.targetPosition())
                            .toLowerCase(Locale.ROOT).contains(query))
                    .toList();
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            super.render(context, mouseX, mouseY, delta);
            List<RescueHistoryEntry> filtered = filteredEntries();
            scroll = Math.max(0, Math.min(scroll, Math.max(0, filtered.size() - 1)));
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 12, 0xFFFFFFFF);
            String scope = playerFilter == null ? "Общая история команды" : "Только игрок: " + playerFilter;
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal(scope + "  •  Записей: " + filtered.size() + "  •  Новые сверху"), width / 2, 62, 0xFF55FFFF);

            int y = 78;
            int bottomLimit = height - 64;
            int renderedEnd = scroll;
            int left = 18, right = width - 18;
            int textX = left + 40;
            int textWidth = Math.max(40, right - textX - 10);
            var network = client == null ? null : client.getNetworkHandler();

            for (int i = scroll; i < filtered.size(); i++) {
                RescueHistoryEntry entry = filtered.get(i);
                String date = new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm:ss")
                        .format(new java.util.Date(entry.timestamp()));
                String outcome = entry.outcome();
                int outcomeColor = outcome.startsWith("SUCCESS") ? 0xFF55FF55
                        : outcome.startsWith("FAILED") ? 0xFFFF5555 : 0xFFFFDD55;

                List<List<OrderedText>> wrapped = new ArrayList<>();
                List<Integer> colors = new ArrayList<>();
                wrapped.add(textRenderer.wrapLines(Text.literal(entry.owner() + "  •  " + date), textWidth));
                colors.add(0xFFFFFFFF);
                wrapped.add(textRenderer.wrapLines(Text.literal("Причина: " + entry.trigger()), textWidth));
                colors.add(0xFF55FFFF);
                wrapped.add(textRenderer.wrapLines(Text.literal("Откуда телепортирован: " + entry.rescuedPosition()), textWidth));
                colors.add(0xFFDDDDDD);
                wrapped.add(textRenderer.wrapLines(Text.literal("Результат: " + outcome + "  •  " + entry.dimension()), textWidth));
                colors.add(outcomeColor);
                wrapped.add(textRenderer.wrapLines(Text.literal("Точка спасения: " + entry.targetPosition()), textWidth));
                colors.add(0xFFAAAAAA);

                int cardHeight = 10;
                for (List<OrderedText> lines : wrapped) cardHeight += Math.max(1, lines.size()) * 11 + 2;
                cardHeight = Math.max(76, cardHeight);
                if (y + cardHeight > bottomLimit && renderedEnd > scroll) break;

                context.fill(left, y, right, y + cardHeight, 0xAA202C32);
                context.fill(left, y, left + 2, y + cardHeight, 0xFF35AFA5);
                var playerEntry = network == null ? null : network.getPlayerListEntry(entry.owner());
                if (playerEntry != null) PlayerSkinDrawer.draw(context, playerEntry.getSkinTextures(), left + 8, y + 8, 24);
                else context.drawItem(new ItemStack(Items.PLAYER_HEAD), left + 8, y + 8);

                int textY = y + 6;
                for (int lineGroup = 0; lineGroup < wrapped.size(); lineGroup++) {
                    List<OrderedText> lines = wrapped.get(lineGroup);
                    for (OrderedText line : lines) {
                        context.drawTextWithShadow(textRenderer, line, textX, textY, colors.get(lineGroup));
                        textY += 11;
                    }
                    textY += 2;
                }
                y += cardHeight + 6;
                renderedEnd = i + 1;
            }

            if (filtered.isEmpty()) context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal(entries.isEmpty() ? "История пока пуста." : "По запросу ничего не найдено."),
                    width / 2, 120, 0xFFAAAAAA);
            String range = filtered.isEmpty() ? "0 записей"
                    : (scroll + 1) + "–" + Math.max(scroll + 1, renderedEnd) + " / " + filtered.size();
            context.drawCenteredTextWithShadow(textRenderer, Text.literal(range), width / 2, height - 52, 0xFFAAAAAA);
        }

        @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
            int count = filteredEntries().size();
            scroll = Math.max(0, Math.min(Math.max(0, count - 1), scroll + (verticalAmount < 0 ? 1 : -1)));
            return true;
        }

        @Override public void close() { client.setScreen(parent); }
    }

    private static final class HelpInfoScreen extends Screen {
        private final Screen parent;
        private boolean infoSection;
        private int scroll;
        private static final List<String> INFO = List.of(
                "AutoFarexPull — All-In-One мод эвакуации для Minecraft 1.21.11.",
                "Один клиент может работать как Host и как Client.",
                "Поддерживаются прямое подключение по LAN и интернет Relay.",
                "Relay хранит реестр комнат, а не игровые координаты.",
                "Временные координаты Relay используются только для сортировки Discover.",
                "Координаты не сохраняются в Supabase и не выводятся в логи.",
                "Host проверяет пароль комнаты перед разрешением координатных обновлений.",
                "Каждый игрок задаёт собственную точку спасения командой /afp stasisat.",
                "Автоспасение использует уровень здоровья и наличие тотема.",
                "В режиме /afp host Farex автоматически экипирует найденный тотем в offhand и освобождает ведущую руку.",
                "Умный инвентарь выбирает еду по голоду, здоровью и насыщению, сохраняет ценные продукты и сортирует полезные ресурсы в хотбар.",
                "Если инвентарь Farex заполнен, AFP оценивает все стаки по полезности, свойствам и количеству и выбрасывает стак с наименьшим баллом.",
                "После смерти или дальней телепортации AFP получает имена домов через TAB, сравнивает координаты и запоминает найденный дом.",
                "Навигация к люку обходит препятствия, поддерживает водные участки, проверяет альтернативные стороны и после взаимодействия возвращает Farex на исходное место.",
                "Настройки сохраняются локально в config игрового экземпляра."
        );
        private static final List<String> HELP = List.of(
                "/afp host <пароль> — запустить Host.",
                "/afp discover — открыть список LAN и Relay-хостов.",
                "/afp connect <адрес> <пароль> — подключиться к LAN Host.",
                "/afp joinlan <адрес> <ник> — открыть подключение к LAN.",
                "/afp joinrelay <комната> <ник> — открыть подключение к Relay.",
                "/afp relay connect <комната> <пароль> — подключиться к Relay.",
                "/afp relay set <URL> — изменить адрес Relay.",
                "/afp relay status — показать настройки Relay.",
                "/afp stasisat — назначить люк, кнопку или рычаг для спасения.",
                "/afp pull — отправить ручной запрос спасения.",
                "/afp enable / disable — включить или выключить автоспасение.",
                "/afp spymode — переключить SpyMode.",
                "/afp reconnect — вручную запустить новый цикл переподключения.",
                "/afp help — открыть справку на разделе HELP.",
                "/afp info — открыть описание мода на разделе INFO.",
                "/afp settings — открыть настройки.",
                "/afp advertisement — настроить автоматическую рекламу в игровом чате.",
                "/afp clients — показать подключённых клиентов Host.",
                "/afp playersinfo — запросить состояние команды (HP, тотемы, броня).",
                "/afp history — открыть общую историю спасений команды; /afp history export — экспортировать; /afp history clear — очистить на Host.",
                "/afp panic — вручную отправить Panic Lockdown всем клиентам комнаты Host.",
                "/afp disconnect — отключить Client и забыть его сессию.",
                "/afp stop — остановить Host.",
                "Настройки клиента: автопереподключение, автоспасение, пороги HP и поломка брони.",
                "Инвентарь Farex в режиме /afp host: ведущая рука освобождается. Если места нет, AFP оценивает стаки, выбрасывает целый стак с минимальным баллом и сохраняет предмет из руки в освободившемся слоте. На клиенте инвентарь не изменяется.",
                "Настройки повторов: число попыток 1–100, интервал от 1 секунды до 10 лет.",
                "Общие настройки: адрес Relay. Значения сохраняются автоматически."
        );

        HelpInfoScreen(Screen parent, boolean infoSection) {
            super(Text.literal("AutoFarexPull — Справка"));
            this.parent = parent;
            this.infoSection = infoSection;
        }

        @Override protected void init() {
            int center = width / 2;
            addDrawableChild(ButtonWidget.builder(Text.literal("INFO"), b -> { infoSection = true; scroll = 0; })
                    .dimensions(center - 105, 42, 100, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("HELP"), b -> { infoSection = false; scroll = 0; })
                    .dimensions(center + 5, 42, 100, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Закрыть"), b -> client.setScreen(parent))
                    .dimensions(center - 70, height - 28, 140, 20).build());
        }

        private List<String> wrappedLines() {
            List<String> wrapped = new ArrayList<>();
            int maxWidth = Math.max(120, width - 72);
            for (String paragraph : (infoSection ? INFO : HELP)) {
                StringBuilder line = new StringBuilder();
                for (String word : paragraph.split("\\s+")) {
                    String candidate = line.isEmpty() ? word : line + " " + word;
                    if (!line.isEmpty() && textRenderer.getWidth(candidate) > maxWidth) {
                        wrapped.add(line.toString());
                        line.setLength(0);
                        line.append(word);
                    } else {
                        if (!line.isEmpty()) line.append(' ');
                        line.append(word);
                    }
                }
                if (!line.isEmpty()) wrapped.add(line.toString());
                wrapped.add("");
            }
            return wrapped;
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            super.render(context, mouseX, mouseY, delta);
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 18, 0xFFFFFFFF);
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal(infoSection ? "О моде и его возможностях" : "Команды и управление"),
                    width / 2, 66, 0xFF55FFFF);
            List<String> lines = wrappedLines();
            int maxLines = Math.max(1, (height - 142) / 12);
            scroll = Math.max(0, Math.min(scroll, Math.max(0, lines.size() - maxLines)));
            int y = 88;
            int end = Math.min(lines.size(), scroll + maxLines);
            // We already cap the rendered line range above; avoid a GUI scissor here.
            // On some client scaling/GUI configurations the scissor clipped the entire text area.
            if (lines.isEmpty()) {
                context.drawTextWithShadow(textRenderer, Text.literal("Нет текста для отображения."), 36, y, 0xFFFFFFFF);
            } else {
                for (int i = scroll; i < end; i++) {
                    context.drawTextWithShadow(textRenderer, Text.literal(lines.get(i)), 36, y, 0xFFFFFFFF);
                    y += 12;
                }
            }
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal((infoSection ? "INFO" : "HELP") + " • " + (lines.isEmpty() ? 0 : scroll + 1)
                            + "/" + lines.size() + " • Колесо мыши — прокрутка"),
                    width / 2, height - 52, 0xFFAAAAAA);
        }

        @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
            List<String> lines = wrappedLines();
            int maxLines = Math.max(1, (height - 142) / 12);
            scroll = Math.max(0, Math.min(Math.max(0, lines.size() - maxLines), scroll + (verticalAmount < 0 ? 1 : -1)));
            return true;
        }

        @Override public void close() { client.setScreen(parent); }
    }

    private static final class ConnectPromptScreen extends Screen {
        private final Screen parent;
        private final boolean relay;
        private final String room;
        private final String address;
        private TextFieldWidget passwordField;
        private ButtonWidget visibilityButton;
        private boolean passwordVisible;

        ConnectPromptScreen(Screen parent, boolean relay, String room, String address) {
            super(Text.literal("Подключение AutoFarexPull"));
            this.parent = parent;
            this.relay = relay;
            this.room = room;
            this.address = address;
        }

        @Override protected void init() {
            int center = width / 2;
            passwordField = new TextFieldWidget(textRenderer, center - 110, 100, 184, 20, Text.literal("Пароль комнаты"));
            passwordField.setMaxLength(128);
            passwordField.setPlaceholder(Text.literal("Пароль AFP"));
            passwordField.addFormatter((value, firstCharacterIndex) ->
                    OrderedText.styledForwardsVisitedString(passwordVisible ? value : "•".repeat(value.length()), Style.EMPTY));
            addDrawableChild(passwordField);
            visibilityButton = addDrawableChild(ButtonWidget.builder(Text.literal("◉"), button -> {
                passwordVisible = !passwordVisible;
                button.setMessage(Text.literal(passwordVisible ? "⊗" : "◉"));
                passwordField.setText(passwordField.getText());
                passwordField.setFocused(true);
            }).dimensions(center + 78, 100, 32, 20).build());

            addDrawableChild(ButtonWidget.builder(Text.literal("ПОДКЛЮЧИТЬСЯ"), button -> submitPassword())
                    .dimensions(center - 110, 140, 220, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Отмена"), button -> client.setScreen(parent))
                    .dimensions(center - 110, 166, 220, 20).build());
            setInitialFocus(passwordField);
        }

        private void submitPassword() {
            String password = passwordField.getText();
            if (password.length() < 4 || password.length() > 128) {
                feedback("Укажи пароль комнаты (4–128 символов).", "red");
                return;
            }
            try {
                if (relay) {
                    relayBaseUrl = normalizeRelayBase(relayBaseUrl);
                    connectRelay(room, password);
                } else {
                    connect(address, PORT, password);
                }
                // Do not return to the stale Discover list after starting a connection.
                activeDiscoverScreen = null;
                client.setScreen(null);
            } catch (Exception e) {
                feedback("Не удалось начать подключение: " + e.getMessage(), "red");
            }
        }

        @Override public boolean keyPressed(KeyInput input) {
            int keyCode = input.key();
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                submitPassword();
                return true;
            }
            return super.keyPressed(input);
        }

        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
            super.render(context, mouseX, mouseY, delta);
            context.drawCenteredTextWithShadow(textRenderer, title, width / 2, 38, 0xFFFFFF);
            context.drawTextWithShadow(textRenderer, Text.literal(relay
                    ? "Relay: " + relayBaseUrl + "   •   Комната: " + room
                    : "LAN: " + address + ":" + PORT), width / 2 - 110, 62, 0xAAAAAA);
            context.drawTextWithShadow(textRenderer, Text.literal("Пароль комнаты:"), width / 2 - 110, 82, 0xCCCCCC);
        }

        @Override public void close() { client.setScreen(parent); }
    }

    private static final class EncryptedLineConnection implements LineConnection {
        private final LineConnection delegate;
        private final javax.crypto.SecretKey key;

        EncryptedLineConnection(LineConnection delegate, String password) throws Exception {
            this.delegate = delegate;
            byte[] salt = "AFP-RELAY-E2E-v1".getBytes(StandardCharsets.UTF_8);
            this.key = new SecretKeySpec(derive(password.toCharArray(), salt), "AES");
        }

        public String readLine() throws Exception {
            String wire = delegate.readLine();
            if (wire == null) return null;
            if ("REAUTH".equals(wire)) return wire;
            if (!wire.startsWith("E1|")) throw new IOException("Некорректный зашифрованный пакет AFP");
            byte[] packed = Base64.getDecoder().decode(wire.substring(3));
            if (packed.length < 28) throw new IOException("Слишком короткий зашифрованный пакет AFP");
            byte[] iv = Arrays.copyOfRange(packed, 0, 12);
            byte[] encrypted = Arrays.copyOfRange(packed, 12, packed.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            String line = new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
            if (delegate instanceof RelayClientTransport relay && "WELCOME".equals(line)) relay.setAuthenticated(true);
            return line;
        }

        public void writeLine(String line) {
            try {
                byte[] iv = new byte[12]; RANDOM.nextBytes(iv);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
                byte[] encrypted = cipher.doFinal(line.getBytes(StandardCharsets.UTF_8));
                byte[] packed = new byte[iv.length + encrypted.length];
                System.arraycopy(iv, 0, packed, 0, iv.length);
                System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
                delegate.writeLine("E1|" + Base64.getEncoder().encodeToString(packed));
            } catch (Exception e) { throw new IllegalStateException("Не удалось зашифровать пакет AFP", e); }
        }

        public void publishPosition(String coordinates) { delegate.publishPosition(coordinates); }
        public void setReadTimeout(int millis) { delegate.setReadTimeout(millis); }
        public void close() { delegate.close(); }
    }

    /** Walks back to the position where Host was started. This is intentionally conservative. */
    private static RescueNavigation planWatchdogNavigation(MinecraftClient mc, Vec3d target, double maxStep) {
        ClientPlayerEntity player = mc == null ? null : mc.player;
        if (player == null || mc.world == null || target == null) return null;
        Vec3d origin = player.getEntityPos();
        double distance = origin.distanceTo(target);
        double dy = target.y - origin.y;
        boolean finalApproach = distance <= maxStep + 2.0 && Math.abs(dy) <= 6.0;
        Vec3d waypoint = target;
        if (!finalApproach) {
            double move = Math.min(maxStep, Math.max(0.0, distance - 1.0));
            double factor = distance <= 0.001 ? 0.0 : move / distance;
            double vertical = Math.max(-4.0, Math.min(4.0, dy * factor));
            waypoint = new Vec3d(origin.x + (target.x - origin.x) * factor,
                    origin.y + vertical, origin.z + (target.z - origin.z) * factor);
        }
        List<BlockPos> goals = new ArrayList<>();
        if (finalApproach) {
            BlockPos center = BlockPos.ofFloored(target);
            if (canStandAt(mc.world, center)) goals.add(center.toImmutable());
        } else {
            BlockPos center = BlockPos.ofFloored(waypoint);
            for (Direction direction : List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST)) {
                for (int offsetY : new int[]{0, 1, -1}) {
                    BlockPos candidate = center.offset(direction).add(0, offsetY, 0);
                    if (canStandAt(mc.world, candidate) && !goals.contains(candidate))
                        goals.add(candidate.toImmutable());
                }
            }
        }
        if (goals.isEmpty()) return null;
        List<BlockPos> path = findRescuePath(mc.world, player, player.getBlockPos(), goals, watchdogBlockedDoors);
        if (path.isEmpty()) return null;
        RescueNavigation nav = new RescueNavigation(
                new RescueRequest("HOST", BlockPos.ofFloored(target), "Location Watchdog return"),
                origin, player.getBlockPos().toImmutable(), mc.world.getRegistryKey(),
                player.getYaw(), player.getPitch(), goals, path, false);
        nav.blockedDoors.addAll(watchdogBlockedDoors);
        return nav;
    }

    private static void failWatchdogNavigation(MinecraftClient mc, String reason) {
        releaseReturnKeys(mc);
        watchdogNavigation = null;
        if (++watchdogReplans >= 3) {
            long now = System.currentTimeMillis();
            watchdogReplans = 0;
            if (now < locationWatchdogNextRecoveryAt) {
                watchdogNextPlanAt = locationWatchdogNextRecoveryAt;
                feedback("Location Watchdog: ожидание безопасного интервала перед повторным Home Recovery.", "yellow");
                return;
            }
            watchdogBlockedDoors.clear();
            // A* path failures are not proof that three recovery cycles failed.
            // Escalation is reserved for registerLocationWatchdogFailure(), which
            // counts independently observed failed Home Recovery cycles.
            feedback("Location Watchdog: безопасный возврат пешком не удался (" + reason
                    + "). Перехожу к проверенному Home Recovery без обвинений в атаке.", "yellow");
            locationWatchdogNextRecoveryAt = now + 10_000L;
            startHomeRecovery(mc, hostAnchor, hostAnchorDimension);
        } else {
            watchdogNextPlanAt = System.currentTimeMillis() + 750L;
            feedback("Location Watchdog: безопасный маршрут не найден/заблокирован (" + watchdogReplans + "/3). Перестраиваю маршрут.", "yellow");
        }
    }

    private static void tickWatchdogNavigation(MinecraftClient mc, ClientPlayerEntity player, long now) {
        if (watchdogNavigationTarget == null || watchdogNavigationTarget.squaredDistanceTo(hostAnchor) > 0.01) {
            watchdogNavigation = null;
            watchdogNavigationTarget = hostAnchor;
            watchdogBlockedDoors.clear();
            watchdogReplans = 0;
        }
        if (watchdogNavigation == null || watchdogNavigation.path.isEmpty()
                || watchdogNavigation.pathIndex >= watchdogNavigation.path.size()) {
            if (now < watchdogNextPlanAt) return;
            RescueNavigation planned = null;
            for (double step : new double[]{18.0, 12.0, 6.0}) {
                planned = planWatchdogNavigation(mc, hostAnchor, step);
                if (planned != null) break;
            }
            if (planned == null) {
                failWatchdogNavigation(mc, "A* не нашёл безопасный путь");
                return;
            }
            watchdogNavigation = planned;
            watchdogNavigationTarget = hostAnchor;
            watchdogNextPlanAt = 0L;
        }
        RescueNavigation nav = watchdogNavigation;
        if (nav == null || nav.pathIndex >= nav.path.size()) return;
        BlockPos waypoint = nav.path.get(nav.pathIndex);
        int blockedDoorCount = nav.blockedDoors.size();
        boolean doorHandled = openDoorOnPath(mc, nav, waypoint);
        watchdogBlockedDoors.addAll(nav.blockedDoors);
        if (nav.blockedDoors.size() > blockedDoorCount) {
            watchdogNavigation = null;
            releaseReturnKeys(mc);
            return;
        }
        if (doorHandled) return;
        Vec3d currentPosition = player.getEntityPos();
        if (nav.lastProgressPosition == null || currentPosition.squaredDistanceTo(nav.lastProgressPosition) >= 0.005) {
            nav.lastProgressPosition = currentPosition;
            nav.stuckTicks = 0;
        } else if (++nav.stuckTicks >= 30) {
            watchdogBlockedDoors.addAll(nav.blockedDoors);
            failWatchdogNavigation(mc, "нет прогресса на текущем участке маршрута");
            return;
        }
        Vec3d waypointCenter = new Vec3d(waypoint.getX() + 0.5, waypoint.getY(), waypoint.getZ() + 0.5);
        double dx = waypointCenter.x - player.getX();
        double dz = waypointCenter.z - player.getZ();
        if (dx * dx + dz * dz < 0.01 && Math.abs(waypointCenter.y - player.getY()) < 0.25) {
            nav.pathIndex++;
            watchdogReplans = 0;
            releaseReturnKeys(mc);
            if (nav.pathIndex >= nav.path.size()) watchdogNavigation = null;
            return;
        }
        aimHorizontallyAt(player, waypointCenter);
        mc.options.forwardKey.setPressed(true);
        mc.options.sprintKey.setPressed(false);
        mc.options.jumpKey.setPressed(waypoint.getY() > player.getBlockPos().getY()
                || player.horizontalCollision || (player.isTouchingWater() && waypoint.getY() > player.getBlockPos().getY()));
    }

    private static void tickReturnToAnchor(MinecraftClient mc) {
        ClientPlayerEntity player = mc.player;
        if (hubRecording || hubReplayActive || hubRecoveryTriggered) {
            if (returningToAnchor) abortReturn(mc);
            return;
        }
        if (healingTask != null) return;
        if (!locationWatchdogEnabled && !forcedAnchorReturnPending) {
            if (returningToAnchor) abortReturn(mc);
            return;
        }
        if (discardRetreatTicks > 0) {
            if (returningToAnchor) abortReturn(mc);
            return;
        }
        if (!HOST_RUNNING.get() || rescueNavigation != null || (!RESCUE_QUEUE.isEmpty() && !forcedAnchorReturnPending)
                || homeRecoveryActive || player == null || mc.world == null) {
            if (returningToAnchor) abortReturn(mc);
            return;
        }
        if (hostAnchor == null || hostAnchorDimension == null) return;
        if (!mc.world.getRegistryKey().equals(hostAnchorDimension)) {
            if (returningToAnchor) abortReturn(mc);
            return;
        }
        if (player.hasVehicle()) { if (returningToAnchor) abortReturn(mc); return; }
        if (mc.currentScreen != null && !(mc.currentScreen instanceof ChatScreen)) {
            if (returningToAnchor) releaseReturnKeys(mc);
            watchdogWaterLastPosition = null;
            watchdogWaterStuckTicks = 0;
            return;
        }
        double distance = player.getEntityPos().distanceTo(hostAnchor);
        if (distance <= 0.9 && canStandAt(mc.world, player.getBlockPos())) {
            if (returningToAnchor) {
                releaseReturnKeys(mc);
                player.setYaw(returnSavedYaw);
                player.setPitch(returnSavedPitch);
                feedback("Farex вернулся на исходную позицию.", "green");
            }
            returningToAnchor = false;
            watchdogNavigation = null;
            watchdogNavigationTarget = null;
            watchdogBlockedDoors.clear();
            watchdogReplans = 0;
            watchdogNextPlanAt = 0L;
            watchdogWaterLastPosition = null;
            watchdogWaterStuckTicks = 0;
            locationWatchdogFailures = 0;
            locationWatchdogNextRecoveryAt = 0L;
            homeRecoveryWalkPending = false;
            forcedAnchorReturnPending = false;
            return;
        }
        if (!returningToAnchor) {
            returningToAnchor = true;
            returnSavedYaw = player.getYaw();
            returnSavedPitch = player.getPitch();
            feedback("Farex смещён. Прокладываю безопасный маршрут к исходной позиции...", "yellow");
        }
        if (player.isTouchingWater()) {
            watchdogNavigation = null;
            watchdogNavigationTarget = null;
            Vec3d current = player.getEntityPos();
            if (watchdogWaterLastPosition == null || current.squaredDistanceTo(watchdogWaterLastPosition) >= 0.005) {
                watchdogWaterLastPosition = current; watchdogWaterStuckTicks = 0;
            } else if (++watchdogWaterStuckTicks >= 30) {
                watchdogWaterLastPosition = null; watchdogWaterStuckTicks = 0;
                failWatchdogNavigation(mc, "нет прогресса при возвращении через воду"); return;
            }
            aimHorizontallyAt(player, hostAnchor);
            mc.options.forwardKey.setPressed(true);
            mc.options.sprintKey.setPressed(false);
            mc.options.jumpKey.setPressed(hostAnchor.y > player.getY() + 0.2);
            return;
        }
        watchdogWaterLastPosition = null;
        watchdogWaterStuckTicks = 0;
        tickWatchdogNavigation(mc, player, System.currentTimeMillis());
    }

        private static void releaseReturnKeys(MinecraftClient mc) {
        mc.options.forwardKey.setPressed(false); mc.options.jumpKey.setPressed(false);
        mc.options.sprintKey.setPressed(false);
    }

    private static void abortReturn(MinecraftClient mc) {
        releaseReturnKeys(mc);
        if (mc.player != null) { mc.player.setYaw(returnSavedYaw); mc.player.setPitch(returnSavedPitch); }
        returningToAnchor = false;
        watchdogNavigation = null;
        watchdogNavigationTarget = null;
        watchdogBlockedDoors.clear();
        watchdogReplans = 0;
        watchdogNextPlanAt = 0L;
        watchdogWaterLastPosition = null;
        watchdogWaterStuckTicks = 0;
    }

    private static boolean isValidStasisBlock(BlockState state) {
        return state != null && (state.isIn(BlockTags.TRAPDOORS) || state.isIn(BlockTags.BUTTONS) || state.isOf(Blocks.LEVER));
    }

    private static boolean hasStasisBubbleColumn(World world, BlockPos center, int verticalRadius) {
        if (world == null || center == null) return false;
        int radius = Math.max(0, Math.min(8, verticalRadius));
        for (int dy = -radius; dy <= radius; dy++) {
            if (world.getBlockState(center.add(0, dy, 0)).isOf(Blocks.BUBBLE_COLUMN)) return true;
        }
        return false;
    }

    private static String stasisType(BlockState state) {
        if (state == null) return "блок";
        if (state.isIn(BlockTags.TRAPDOORS)) return "люк";
        if (state.isIn(BlockTags.BUTTONS)) return "кнопка";
        if (state.isOf(Blocks.LEVER)) return "рычаг";
        return "блок";
    }

    private static void aimAndInteract(MinecraftClient mc, RescueRequest request) {
        ClientPlayerEntity player = mc.player;
        if (player == null || mc.world == null || mc.interactionManager == null) return;
        BlockPos target = request.pos;
        if (target == null) { feedback("У клиента " + request.owner + " не задана точка спасения!", "red"); return; }
        BlockState state = mc.world.getBlockState(target);
        if (!isValidStasisBlock(state)) { feedback("Точка спасения " + request.owner + " больше не является люком, кнопкой или рычагом: " + target.toShortString(), "red"); recordRescueHistory(mc, request, "FAILED: точка спасения недействительна"); return; }
        recordRescueHistory(mc, request, "START: запрос принят");

        float oldYaw = player.getYaw(), oldPitch = player.getPitch();

        // Try the exact current position first. If the stasis block is already in reach,
        // Farex must interact immediately instead of taking an unnecessary lap around it.
        // On rejection, the navigation state machine marks this position as failed and
        // deliberately moves to another access side.
        List<BlockPos> goals = new ArrayList<>();
        for (Direction direction : List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST)) {
            for (int dy : new int[]{0, 1, -1}) {
                BlockPos candidate = target.offset(direction).add(0, dy, 0);
                if (canStandAt(mc.world, candidate) && !goals.contains(candidate)) goals.add(candidate);
            }
        }
        List<BlockPos> path = List.of();
        rescueNavigation = new RescueNavigation(request, player.getEntityPos(), player.getBlockPos().toImmutable(),
                mc.world.getRegistryKey(), oldYaw, oldPitch, goals, path, false);
        rescueNavigation.activeAccessGoal = player.getBlockPos().toImmutable();
        rescueBreakingBlock = null;
    }

    private static void startRescueNavigation(MinecraftClient mc, RescueRequest request, float oldYaw, float oldPitch) {
        ClientPlayerEntity player = mc.player;
        if (player == null || mc.world == null) return;
        BlockPos target = request.pos;
        List<BlockPos> goals = new ArrayList<>();
        for (Direction direction : List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST)) {
            for (int dy : new int[]{0, 1, -1}) {
                BlockPos candidate = target.offset(direction).add(0, dy, 0);
                if (canStandAt(mc.world, candidate) && !goals.contains(candidate)) goals.add(candidate);
            }
        }
        List<BlockPos> visibleGoals = goals.stream()
                .filter(candidate -> canSeeTargetFrom(mc.world, player, candidate, target)).toList();
        List<BlockPos> routeGoals = visibleGoals.isEmpty() ? goals : visibleGoals;
        List<BlockPos> path = findRescuePath(mc.world, player, player.getBlockPos(), routeGoals);
        if (path.isEmpty() && !routeGoals.equals(goals)) path = findRescuePath(mc.world, player, player.getBlockPos(), goals);
        rescueNavigation = new RescueNavigation(request, player.getEntityPos(), player.getBlockPos().toImmutable(),
                mc.world.getRegistryKey(), oldYaw, oldPitch, goals, path, visibleGoals.size() == 1);
        if (!path.isEmpty()) rescueNavigation.activeAccessGoal = path.get(path.size() - 1).toImmutable();
        rescueBreakingBlock = null;
        if (path.isEmpty()) {
            feedback("Не найден безопасный подход к точке спасения. Проверю доступные стороны и препятствия.", "yellow");
        } else {
            feedback("Прокладываю маршрут к точке спасения...", "yellow");
        }
    }

    private static void refreshRescueAccessGoals(MinecraftClient mc, RescueNavigation nav) {
        if (mc == null || mc.world == null || nav == null) return;
        List<BlockPos> refreshed = new ArrayList<>();
        BlockPos target = nav.request.pos;
        for (Direction direction : List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST)) {
            for (int dy : new int[]{0, 1, -1}) {
                BlockPos candidate = target.offset(direction).add(0, dy, 0);
                if (canStandAt(mc.world, candidate) && !refreshed.contains(candidate)) refreshed.add(candidate.toImmutable());
            }
        }
        nav.goals = refreshed;
    }

    /** Retry against the live world for several seconds; stasis chambers can change collision after teleport. */
    private static boolean retryRescuePath(MinecraftClient mc, RescueNavigation nav) {
        if (mc == null || mc.player == null || mc.world == null || nav == null) return false;
        long now = System.currentTimeMillis();
        if (now < nav.nextPathRetryAt) return true;
        if (nav.pathRetryAttempts >= 12) return false;
        nav.pathRetryAttempts++;
        nav.nextPathRetryAt = now + 350L;
        refreshRescueAccessGoals(mc, nav);
        nav.rejectedAccessGoals.clear();
        if (planNextRescueAccess(mc, nav)) {
            nav.pathRetryAttempts = 0;
            nav.nextPathRetryAt = 0L;
            feedback("Мир вокруг точки спасения изменился. Повторная проверка нашла безопасный маршрут.", "green");
        }
        return true;
    }

    private static boolean planNextRescueAccess(MinecraftClient mc, RescueNavigation nav) {
        ClientPlayerEntity player = mc.player;
        if (player == null || mc.world == null) return false;
        List<BlockPos> remaining = nav.goals.stream()
                .filter(goal -> !nav.rejectedAccessGoals.contains(goal))
                .filter(goal -> canStandAt(mc.world, goal))
                .toList();
        if (remaining.isEmpty()) return false;

        List<BlockPos> visible = remaining.stream()
                .filter(goal -> canSeeTargetFrom(mc.world, player, goal, nav.request.pos))
                .toList();
        List<BlockPos> preferred = visible.isEmpty() ? remaining : visible;
        List<BlockPos> nextPath = findRescuePath(mc.world, player, player.getBlockPos(), preferred, nav.blockedDoors);
        if (nextPath.isEmpty() && !preferred.equals(remaining)) {
            nextPath = findRescuePath(mc.world, player, player.getBlockPos(), remaining, nav.blockedDoors);
        }
        if (nextPath.isEmpty()) return false;

        nav.path = nextPath;
        nav.pathIndex = nextPath.size() > 1 ? 1 : 0;
        nav.activeAccessGoal = nextPath.get(nextPath.size() - 1).toImmutable();
        nav.waitingForAimSync = false;
        nav.aimSyncTicks = 0;
        nav.lastProgressPosition = player.getEntityPos();
        nav.stuckTicks = 0;
        nav.accessWaitTicks = 0;
        return true;
    }

    private static boolean tryRescueInteractionAtAccess(MinecraftClient mc, RescueNavigation nav) {
        ClientPlayerEntity player = mc.player;
        if (player == null || mc.world == null || mc.interactionManager == null
                || nav.activeAccessGoal == null || nav.pathIndex < nav.path.size()
                || !player.getBlockPos().equals(nav.activeAccessGoal)) return false;

        // In SpyMode the Host normally holds Shift continuously. Some servers reject
        // block interactions while the player is sneaking, so briefly release sneak,
        // let that state and the new look direction reach the server, then click.
        if (spyMode && HOST_RUNNING.get()) {
            rescueInteractionActive = true;
            mc.options.sneakKey.setPressed(false);
            spySneakForced = false;
        }
        // The server validates reach and hit direction using the last rotation packet.
        // Keep the player stationary while the updated rotation/sneak state is sent.
        releaseReturnKeys(mc);
        mc.interactionManager.cancelBlockBreaking();
        rescueBreakingBlock = null;
        aimAt(player, stasisAimPoint(mc.world, nav.request.pos));
        if (!nav.waitingForAimSync) {
            nav.waitingForAimSync = true;
            nav.aimSyncTicks = 0;
            return true;
        }
        if (++nav.aimSyncTicks < 2) return true;

        HitResult hit = player.raycast((float) player.getBlockInteractionRange(), 1.0f, false);
        if (hit instanceof BlockHitResult blockHit && blockHit.getBlockPos().equals(nav.request.pos)) {
            var result = mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, blockHit);
            if (result.isAccepted()) {
                nav.waitingForAimSync = false;
                rescueInteractionActive = false;
                feedback("Спасение: " + nav.request.owner + " — взаимодействие с "
                        + stasisType(mc.world.getBlockState(nav.request.pos)) + " принято.", "gold");
                if (postPullHealingEnabled) {
                    nav.waitingForHealing = true;
                    lastDoctorResult = null;
                    doctorLastRescuedOwner = nav.request.owner;
                    doctorLastRescuedPos = nav.request.pos.toImmutable();
                    doctorDuplicateBlockUntil = Long.MAX_VALUE;
                    RESCUE_QUEUE.removeIf(queued -> queued.owner != null && nav.request.owner != null
                            && queued.owner.equalsIgnoreCase(nav.request.owner)
                            && Objects.equals(queued.pos, nav.request.pos));
                    String healingTarget = "HOST".equalsIgnoreCase(nav.request.owner)
                            ? player.getGameProfile().name() : nav.request.owner;
                    startPostRescueHealing(healingTarget);
                } else {
                    lastDoctorResult = "Doctor отключён в настройках.";
                    beginRescueReturn(mc, nav);
                }
                return true;
            }
        }

        // A rejected interaction is tied to this exact standing position. Do not
        // repeat it here: mark this side failed and physically path to another side.
        nav.waitingForAimSync = false;
        rescueInteractionActive = false;
        nav.rejectedAccessGoals.add(nav.activeAccessGoal.toImmutable());
        if (!nav.accessRejectionReported) {
            feedback("Сервер отклонил взаимодействие с этой стороны. Перехожу к другой стороне точки спасения.", "yellow");
            nav.accessRejectionReported = true;
        }
        nav.activeAccessGoal = null;
        if (!planNextRescueAccess(mc, nav)) {
            if (!retryRescuePath(mc, nav))
                abortRescueNavigation(mc, "Сервер отклонил взаимодействие со всех доступных сторон точки спасения после повторных проверок.");
        }
        return true;
    }

    private static void tickRescueNavigation(MinecraftClient mc) {
        RescueNavigation nav = rescueNavigation;
        ClientPlayerEntity player = mc.player;
        if (nav == null) return;
        if (nav.waitingForHealing) return;
        if (discardRetreatTicks > 0) {
            // A rescue request takes priority over the short inventory discard retreat.
            discardRetreatTicks = 0;
            releaseReturnKeys(mc);
            if (player != null) player.setYaw(discardOriginalYaw);
            if (mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();
            rescueBreakingBlock = null;
            return;
        }
        if (mc.currentScreen != null || (player != null && player.isUsingItem())) {
            releaseReturnKeys(mc);
            if (mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();
            rescueBreakingBlock = null;
            return;
        }
        if (!HOST_RUNNING.get() || player == null || mc.world == null || mc.interactionManager == null
                || !mc.world.getRegistryKey().equals(nav.dimension) || !player.isAlive()
                || System.currentTimeMillis() - nav.startedAt > 60000L) {
            abortRescueNavigation(mc, "Навигация к точке спасения остановлена.");
            return;
        }
        if (nav.returning) {
            tickRescueReturn(mc, nav);
            return;
        }
        BlockState targetState = mc.world.getBlockState(nav.request.pos);
        if (!isValidStasisBlock(targetState)) {
            if (nav.invalidTargetSince == 0L) nav.invalidTargetSince = System.currentTimeMillis();
            if (System.currentTimeMillis() - nav.invalidTargetSince < 2500L) return;
            abortRescueNavigation(mc, "Точка спасения не восстановилась после повторной проверки: блок больше не является люком, кнопкой или рычагом.");
            return;
        }
        nav.invalidTargetSince = 0L;
        // Interact only after physically reaching the selected access position.
        // Never repeat a rejected click from the same side on consecutive ticks.
        if (tryRescueInteractionAtAccess(mc, nav)) return;
        if (nav.path.isEmpty() && nav.nextPathRetryAt > System.currentTimeMillis()) return;
        if (nav.path.isEmpty() || nav.pathIndex >= nav.path.size()) {
            if (tryBreakRescueObstruction(mc, nav.request.pos, 4.5f)) return;
            if (!planNextRescueAccess(mc, nav)) {
                if (retryRescuePath(mc, nav)) return;
                abortRescueNavigation(mc, "После повторных проверок не удалось найти безопасный подход к точке спасения.");
                return;
            }
            if (tryRescueInteractionAtAccess(mc, nav)) return;
        }
        BlockPos waypoint = nav.path.get(nav.pathIndex);
        // Revalidate every next node against the live collision world. A stasis
        // chamber may close a block after teleport and invalidate a previously safe route.
        if (!canStandAt(mc.world, waypoint)) {
            nav.path = List.of();
            nav.pathIndex = 0;
            nav.activeAccessGoal = null;
            if (retryRescuePath(mc, nav)) return;
            abortRescueNavigation(mc, "Следующая точка маршрута стала небезопасной; повторные проверки не нашли обход.");
            return;
        }
        if (openDoorOnPath(mc, nav, waypoint)) return;

        // Baritone-style progress watchdog: detect a route that exists on paper but
        // does not move the player, then re-plan from the actual current position.
        Vec3d currentPosition = player.getEntityPos();
        if (nav.lastProgressPosition == null
                || currentPosition.squaredDistanceTo(nav.lastProgressPosition) >= 0.04) {
            nav.lastProgressPosition = currentPosition;
            nav.stuckTicks = 0;
        } else if (++nav.stuckTicks >= 30) {
            nav.stuckTicks = 0;
            nav.lastProgressPosition = currentPosition;
            nav.stuckReplans++;
            List<BlockPos> availableGoals = nav.goals.stream()
                    .filter(goal -> !nav.rejectedAccessGoals.contains(goal)).toList();
            List<BlockPos> replanned = findRescuePath(mc.world, player, player.getBlockPos(), availableGoals, nav.blockedDoors);
            if (replanned.isEmpty() && nav.stuckReplans <= 2) {
                List<BlockPos> alternateGoals = availableGoals.stream()
                        .filter(goal -> !goal.equals(player.getBlockPos())).toList();
                replanned = findRescuePath(mc.world, player, player.getBlockPos(), alternateGoals, nav.blockedDoors);
            }
            if (replanned.isEmpty()) {
                if (retryRescuePath(mc, nav)) return;
                abortRescueNavigation(mc, "Farex застрял: после повторных проверок безопасный маршрут не найден.");
                return;
            }
            nav.path = replanned;
            nav.pathIndex = replanned.size() > 1 ? 1 : 0;
            nav.activeAccessGoal = replanned.get(replanned.size() - 1).toImmutable();
            nav.waitingForAimSync = false;
            nav.aimSyncTicks = 0;
            if (nav.stuckReplans == 1) feedback("Маршрут заблокирован. Перестраиваю путь от текущей позиции...", "yellow");
            return;
        }
        Vec3d waypointCenter = new Vec3d(waypoint.getX() + 0.5, waypoint.getY(), waypoint.getZ() + 0.5);
        double dx = waypointCenter.x - player.getX();
        double dz = waypointCenter.z - player.getZ();
        if (dx * dx + dz * dz < 0.01 && Math.abs(waypointCenter.y - player.getY()) < 0.25) {
            nav.pathIndex++;
            return;
        }
        aimHorizontallyAt(player, waypointCenter);
        mc.options.forwardKey.setPressed(true);
        mc.options.sprintKey.setPressed(false);
        boolean needsJump = waypoint.getY() > player.getBlockPos().getY() || player.horizontalCollision
                || (player.isTouchingWater() && waypoint.getY() > player.getBlockPos().getY());
        mc.options.jumpKey.setPressed(needsJump);
        if (player.horizontalCollision) {
            if (tryBreakRescueObstruction(mc, nav.request.pos, 3.5f)) {
                mc.options.forwardKey.setPressed(false);
                mc.options.jumpKey.setPressed(false);
            } else {
                List<BlockPos> availableGoals = nav.goals.stream()
                        .filter(goal -> !nav.rejectedAccessGoals.contains(goal)).toList();
                nav.path = findRescuePath(mc.world, player, player.getBlockPos(), availableGoals, nav.blockedDoors);
                nav.pathIndex = nav.path.size() > 1 ? 1 : 0;
                if (nav.path.isEmpty()) {
                    if (!retryRescuePath(mc, nav))
                        abortRescueNavigation(mc, "Путь заблокирован, а после повторных проверок безопасный обход не найден.");
                } else {
                    nav.pathRetryAttempts = 0;
                    nav.nextPathRetryAt = 0L;
                    nav.activeAccessGoal = nav.path.get(nav.path.size() - 1).toImmutable();
                    nav.waitingForAimSync = false;
                    nav.aimSyncTicks = 0;
                }
            }
        }
    }

    private static void tickRescueReturn(MinecraftClient mc, RescueNavigation nav) {
        ClientPlayerEntity player = mc.player;
        if (player == null) return;
        if (nav.pathIndex < nav.path.size()) {
            BlockPos waypoint = nav.path.get(nav.pathIndex);
            if (openDoorOnPath(mc, nav, waypoint)) return;
            Vec3d center = new Vec3d(waypoint.getX() + 0.5, waypoint.getY(), waypoint.getZ() + 0.5);
            double dx = center.x - player.getX(), dz = center.z - player.getZ();
            if (dx * dx + dz * dz < 0.16 && Math.abs(center.y - player.getY()) < 0.75) {
                nav.pathIndex++;
                return;
            }
            aimHorizontallyAt(player, center);
            mc.options.forwardKey.setPressed(true);
            mc.options.sprintKey.setPressed(false);
            mc.options.jumpKey.setPressed(waypoint.getY() > player.getBlockPos().getY() || player.horizontalCollision
                    || (player.isTouchingWater() && waypoint.getY() > player.getBlockPos().getY()));
            return;
        }
        double distanceSquared = player.getEntityPos().squaredDistanceTo(nav.origin);
        if (distanceSquared > 0.04) {
            aimHorizontallyAt(player, nav.origin);
            mc.options.forwardKey.setPressed(true);
            mc.options.jumpKey.setPressed(player.horizontalCollision);
            return;
        }
        finishRescueNavigation(mc, nav, "Farex вернулся на исходную позицию после спасения.");
    }

    private static void beginRescueReturn(MinecraftClient mc, RescueNavigation nav) {
        if (nav == null) return;
        forcedAnchorReturnPending = true;
        String doctorSummary = lastDoctorResult == null ? "Pull подтверждён." : "Doctor: " + lastDoctorResult;
        finishRescueNavigation(mc, nav, doctorSummary + " Возвращаюсь к Host Anchor.");
    }

    private static void finishRescueNavigation(MinecraftClient mc, RescueNavigation nav, String message) {
        rescueInteractionActive = false;
        releaseRescueHoldWhenReady(nav.request.owner);
        releaseReturnKeys(mc);
        if (mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();
        rescueBreakingBlock = null;
        if (mc.player != null) { mc.player.setYaw(nav.savedYaw); mc.player.setPitch(nav.savedPitch); }
        rescueNavigation = null;
        String lowerMessage = message == null ? "" : message.toLowerCase(Locale.ROOT);
        boolean doctorFailure = lowerMessage.contains("doctor не запущен")
                || lowerMessage.contains("лечение не удалось") || lowerMessage.contains("лечение пропущено")
                || lowerMessage.contains("не найден") || lowerMessage.contains("не нашлось")
                || lowerMessage.contains("не удалось") || lowerMessage.contains("не ответил")
                || lowerMessage.contains("не подтверд") || lowerMessage.contains("недоступ")
                || lowerMessage.contains("отклонил") || lowerMessage.contains("остановлено")
                || lowerMessage.contains("отменено") || lowerMessage.contains("ошиб")
                || lowerMessage.contains("таймаут") || lowerMessage.contains("превышено")
                || lowerMessage.contains("не отвечает") || lowerMessage.contains("закончился до полного");
        recordRescueHistory(mc, nav.request, (doctorFailure ? "PARTIAL: " : "SUCCESS: ") + message);
        feedback(message, doctorFailure ? "yellow" : "green");
    }

    private static void abortRescueNavigation(MinecraftClient mc, String message) {
        if (healingTask != null || (rescueNavigation != null && rescueNavigation.waitingForHealing)) {
            feedback("Doctor активен: сброс RescueNavigation отложен до завершения лечения.", "yellow");
            return;
        }
        RescueNavigation nav = rescueNavigation;
        if (healingTask != null) finishPostRescueHealing(mc, "Лечение прервано вместе с навигацией спасения.");
        if (nav != null) releaseRescueHoldWhenReady(nav.request.owner);
        rescueInteractionActive = false;
        releaseReturnKeys(mc);
        if (mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();
        rescueBreakingBlock = null;
        if (nav != null && mc.player != null) { mc.player.setYaw(nav.savedYaw); mc.player.setPitch(nav.savedPitch); }
        rescueNavigation = null;
        if (nav != null) recordRescueHistory(mc, nav.request, "FAILED: " + message);
        feedback(message, "red");
    }

    private static String currentGameModeCommand(ClientPlayerEntity player) {
        if (player == null) return "survival";
        if (player.isSpectator()) return "spectator";
        if (player.isCreative()) return "creative";
        return player.getAbilities().allowModifyWorld ? "survival" : "adventure";
    }

    private static String creativeModeCommand(HealingTask task, String mode) {
        String serverHash = pearlServerFingerprint(MinecraftClient.getInstance());
        if ("creative".equals(mode) && creativeModeCommandHint != null
                && Objects.equals(creativeModeCommandHintServerHash, serverHash))
            return creativeModeCommandHint;
        String root = task != null && task.creativeCommandUsed != null
                && Set.of("gamemode", "gm").contains(task.creativeCommandUsed)
                ? task.creativeCommandUsed
                : creativeCommandHint != null && Set.of("gamemode", "gm").contains(creativeCommandHint)
                    && Objects.equals(creativeCommandHintServerHash, serverHash)
                    ? creativeCommandHint : "gamemode";
        return root + " " + mode;
    }

    private static void beginHealingModeSwitch(MinecraftClient mc, HealingTask task, String targetMode) {
        if (mc == null || mc.player == null || task == null || mc.getNetworkHandler() == null
                || targetMode == null || targetMode.isBlank()) return;
        if (targetMode.equals(currentGameModeCommand(mc.player))) {
            task.modeSwitchTarget = null;
            return;
        }
        if ("creative".equals(targetMode)
                && (creativeModeCommandHint == null || !Objects.equals(creativeModeCommandHintServerHash, pearlServerFingerprint(mc)))
                && !task.creativeProbeAttempted && !task.creativeSuggestionsPending) {
            requestCreativeModeSuggestions(mc, task);
            return;
        }
        task.modeSwitchTarget = targetMode;
        task.modeSwitchCandidates.clear();
        task.modeSwitchCandidateIndex = 0;
        task.modeSwitchLastCommand = null;
        task.modeSwitchNextAt = 0L;
        String serverHash = pearlServerFingerprint(mc);
        if ("survival".equals(targetMode)) {
            if (survivalCommandHint != null && Objects.equals(survivalCommandHintServerHash, serverHash))
                addUniqueModeCommand(task, survivalCommandHint);
            if (creativeCommandHint != null && Set.of("gamemode", "gm").contains(creativeCommandHint)
                    && Objects.equals(creativeCommandHintServerHash, serverHash)) {
                addUniqueModeCommand(task, creativeCommandHint + " 0");
                addUniqueModeCommand(task, creativeCommandHint + " survival");
            }
            addUniqueModeCommand(task, "gamemode survival");
            addUniqueModeCommand(task, "gamemode 0");            addUniqueModeCommand(task, "gm 0");
            addUniqueModeCommand(task, "gm survival");
        } else if ("creative".equals(targetMode)) {
            if (creativeModeCommandHint != null && Objects.equals(creativeModeCommandHintServerHash, serverHash))
                addUniqueModeCommand(task, creativeModeCommandHint);
            if (task.creativeCommandUsed != null && Set.of("gamemode", "gm").contains(task.creativeCommandUsed)) {                addUniqueModeCommand(task, task.creativeCommandUsed + " creative");
                addUniqueModeCommand(task, task.creativeCommandUsed + " 1");
            }
            if (creativeCommandHint != null && Set.of("gamemode", "gm").contains(creativeCommandHint)
                    && Objects.equals(creativeCommandHintServerHash, serverHash)) {
                addUniqueModeCommand(task, creativeCommandHint + " creative");
                addUniqueModeCommand(task, creativeCommandHint + " 1");
            }
            addUniqueModeCommand(task, "gamemode creative");
            addUniqueModeCommand(task, "gm creative");
            addUniqueModeCommand(task, "gamemode 1");
            addUniqueModeCommand(task, "gm 1");
        } else if ("adventure".equals(targetMode)) {
            addUniqueModeCommand(task, "gamemode adventure");
            addUniqueModeCommand(task, "gm adventure");
            addUniqueModeCommand(task, "gamemode 2");
            addUniqueModeCommand(task, "gm 2");
        } else if ("spectator".equals(targetMode)) {
            addUniqueModeCommand(task, "gamemode spectator");
            addUniqueModeCommand(task, "gm spectator");
            addUniqueModeCommand(task, "gamemode 3");
            addUniqueModeCommand(task, "gm 3");
        }
    }

    private static void addUniqueModeCommand(HealingTask task, String command) {
        if (command != null && !command.isBlank() && !task.modeSwitchCandidates.contains(command))
            task.modeSwitchCandidates.add(command);
    }

    /** Sends one mode command at a time and confirms the actual game mode before continuing. */
    private static boolean tickHealingModeSwitch(MinecraftClient mc, HealingTask task, long now) {
        if (task == null || task.modeSwitchTarget == null) return false;        if (mc == null || mc.player == null || mc.getNetworkHandler() == null) return true;
        String targetMode = task.modeSwitchTarget;
        if (targetMode.equals(currentGameModeCommand(mc.player))) {
            String successfulCommand = task.modeSwitchLastCommand;            String serverHash = pearlServerFingerprint(mc);
            if (successfulCommand != null && successfulCommand.contains(" ")) {
                String root = successfulCommand.substring(0, successfulCommand.indexOf(' '));
                if (Set.of("gamemode", "gm").contains(root)) {
                    task.creativeCommandUsed = root;
                    creativeCommandHint = root;
                    creativeCommandHintServerHash = serverHash;
                    if ("creative".equals(targetMode)) {
                        creativeModeCommandHint = successfulCommand;
                        creativeModeCommandHintServerHash = serverHash;
                    } else if ("survival".equals(targetMode)) {
                        survivalCommandHint = successfulCommand;
                        survivalCommandHintServerHash = serverHash;
                    }
                    savePersistentSettings();
                    publishCreativeCommandHint(root);                }
            }            if ("survival".equals(targetMode)) {                task.initialSurvivalModeChecked = true;
                task.survivalModeSwitchAttempted = true;
                feedback("Survival подтверждён. Продолжаю лечение с пустой ведущей рукой.", "green");
            } else if ("creative".equals(targetMode)) {
                task.creativeCommandAttempted = true;
                feedback("Creative подтверждён. Проверяю пополнение лечебных зелий.", "green");
            }
            task.modeSwitchTarget = null;
            task.modeSwitchCandidates.clear();
            task.modeSwitchCandidateIndex = 0;
            task.modeSwitchNextAt = 0L;
            if ("creative".equals(targetMode) && task.creativeRefillPending) {
                task.creativeRefillPending = false;
                requestCreativePotionRefill(mc, task, now);
            } else if (task.creativePhase == 3) {
                task.creativePhase = 0;
                if (task.postHealingRefillInProgress)
                    finishPostRescueHealing(mc, task.postHealingFinishMessage);
                else if (task.resumeHealingAfterRefill) {
                    task.resumeHealingAfterRefill = false;
                    task.throwsUsed = 0;
                    task.creativeProbeAttempted = false;
                    task.nextActionAt = now + 900L;
                    feedback("Возврат в Survival подтверждён. Продолжаю лечение до достижения 90% HP.", "green");
                }
            }
            return false;
        }
        if (now < task.modeSwitchNextAt) return true;
        if (task.modeSwitchCandidateIndex >= task.modeSwitchCandidates.size()) {
            task.modeSwitchTarget = null;
            task.modeSwitchCandidates.clear();
            task.modeSwitchCandidateIndex = 0;
            if ("survival".equals(targetMode)) {
                feedback("Doctor остановлен: сервер не подтвердил переключение в Survival. Бросать зелья из неподтверждённого режима нельзя.", "red");
                finishPostRescueHealing(mc, "Лечение отменено: не удалось подтвердить Survival.");
                return true;
            } else if ("creative".equals(targetMode)) {
                task.creativeRefillPending = false;
                feedback("Сервер не подтвердил Creative. Автоматическое пополнение пропущено.", "yellow");
                if (task.postHealingRefillInProgress)
                    finishPostRescueHealing(mc, task.postHealingFinishMessage + " Creative недоступен, поэтому запас не пополнен.");
            }
            return false;
        }
        String command = task.modeSwitchCandidates.get(task.modeSwitchCandidateIndex++);
        task.modeSwitchLastCommand = command;
        task.modeSwitchNextAt = now + 1400L;
        mc.getNetworkHandler().sendChatCommand(command);
        feedback("Проверяю команду /" + command + " для режима " + targetMode + "...", "aqua");
        return true;
    }

    private static String desiredHealingRestoreMode(HealingTask task) {
        return task == null ? "survival" : task.restoreToCreative ? "creative" : task.originalGameModeCommand;
    }

    private static String creativeRestoreCommand(HealingTask task) {
        return creativeModeCommand(task, desiredHealingRestoreMode(task));
    }

    private static void setRemoteRescueHold(String playerName, boolean hold) {
        if (playerName == null || playerName.isBlank() || "HOST".equalsIgnoreCase(playerName)) return;
        String frame = "RESCUE_HOLD|" + (hold ? "1" : "0");
        for (ClientPeer peer : PEERS.values()) {
            if (peer.name.equalsIgnoreCase(playerName)) {
                try { peer.connection.writeLine(frame); } catch (Exception ignored) { }
            }
        }
    }

    private static boolean reserveEmptyHealingHand(MinecraftClient mc, boolean protectSelected) {
        ClientPlayerEntity player = mc == null ? null : mc.player;
        if (player == null || mc.interactionManager == null
                || mc.currentScreen != null || player.currentScreenHandler != player.playerScreenHandler) return false;
        int selected = player.getInventory().getSelectedSlot();
        if (player.getInventory().getStack(selected).isEmpty()) return true;
        int destination = -1;
        for (int slot = 0; slot < 36; slot++) {
            if (slot != selected && player.getInventory().getStack(slot).isEmpty()) {
                destination = slot;
                break;
            }
        }
        if (destination < 0) {
            int discardSlot = findLowestValueDiscardSlot(player, protectSelected ? selected : -1);
            if (discardSlot < 0) return false;
            float originalYaw = player.getYaw();
            player.setYaw(originalYaw + 90.0f);
            mc.interactionManager.clickSlot(player.playerScreenHandler.syncId,
                    inventoryIndexToHandlerSlot(discardSlot), 1, SlotActionType.THROW, player);
            player.setYaw(originalYaw);
            feedback("Smart Inventory: выбросил целый стак с минимальной ценностью, чтобы освободить место для лечения.", "yellow");
            if (discardSlot == selected) return player.getInventory().getStack(selected).isEmpty();
            destination = discardSlot;
        }
        int syncId = player.playerScreenHandler.syncId;
        mc.interactionManager.clickSlot(syncId, inventoryIndexToHandlerSlot(selected), 0, SlotActionType.PICKUP, player);
        mc.interactionManager.clickSlot(syncId, inventoryIndexToHandlerSlot(destination), 0, SlotActionType.PICKUP, player);
        lastSmartInventoryAction = System.currentTimeMillis();
        return player.getInventory().getStack(selected).isEmpty();
    }

    private static void startDoctorPreparation(MinecraftClient mc) {
        if (!HOST_RUNNING.get() || mc == null || mc.player == null || mc.world == null
                || mc.getNetworkHandler() == null) return;
        String serverHash = pearlServerFingerprint(mc);
        if (doctorPreparation != null && Objects.equals(doctorPreparation.serverHash, serverHash)) return;
        DoctorPreparation prep = new DoctorPreparation(serverHash);
        String currentMode = currentGameModeCommand(mc.player);
        if ("creative".equals(currentMode)) {
            prep.targets.add("survival");
            prep.targets.add("creative");
        } else {
            prep.targets.add("creative");
            prep.targets.add("survival");
            prep.targets.add("creative");
        }
        doctorPreparation = prep;
        feedback("Doctor: заранее проверяю команды GM1 и GM0 для этого сервера. После проверки останусь в Creative и пополню Regeneration II.", "aqua");
    }

    private static List<String> doctorModeCandidates(String mode, String serverHash) {
        LinkedHashSet<String> candidates = new LinkedHashSet<>();
        if ("creative".equals(mode)) {
            if (creativeModeCommandHint != null && Objects.equals(creativeModeCommandHintServerHash, serverHash))
                candidates.add(creativeModeCommandHint);
            if (creativeCommandHint != null && Set.of("gamemode", "gm").contains(creativeCommandHint)
                    && Objects.equals(creativeCommandHintServerHash, serverHash)) {
                candidates.add(creativeCommandHint + " creative");
                candidates.add(creativeCommandHint + " 1");
            }
            candidates.add("gamemode creative");
            candidates.add("gamemode 1");
            candidates.add("gm creative");
            candidates.add("gm 1");
        } else {            if (survivalCommandHint != null && Objects.equals(survivalCommandHintServerHash, serverHash))
                candidates.add(survivalCommandHint);
            if (creativeCommandHint != null && Set.of("gamemode", "gm").contains(creativeCommandHint)
                    && Objects.equals(creativeCommandHintServerHash, serverHash)) {
                candidates.add(creativeCommandHint + " 0");
                candidates.add(creativeCommandHint + " survival");
            }
            candidates.add("gamemode 0");
            candidates.add("gamemode survival");
            candidates.add("gm 0");
            candidates.add("gm survival");
        }
        return new ArrayList<>(candidates);
    }

    private static void tickDoctorPreparation(MinecraftClient mc) {
        DoctorPreparation prep = doctorPreparation;
        if (prep == null) return;
        if (!HOST_RUNNING.get() || mc == null || mc.player == null || mc.world == null
                || mc.getNetworkHandler() == null) return;
        if (!Objects.equals(prep.serverHash, pearlServerFingerprint(mc))) {
            doctorPreparation = null;
            feedback("Doctor: предварительная проверка отменена — сервер изменился.", "yellow");
            return;
        }
        long now = System.currentTimeMillis();
        ClientPlayerEntity player = mc.player;

        if (prep.refillStarted) {
            if (countStrongRegenerationSplashPotions(player) > prep.potionsBeforeGive) {
                doctorPreparation = null;
                feedback("Doctor готов: Farex остаётся в Creative, запас взрывной Регенерации II пополнен.", "green");
            } else if (now - prep.refillStartedAt > 4000L) {
                doctorPreparation = null;
                feedback("Doctor: Creative подтверждён, но сервер не подтвердил выдачу Regeneration II. Лечение не будет притворяться успешным.", "red");
            }
            return;
        }

        if (prep.targetMode == null) {            if (prep.targetIndex >= prep.targets.size()) {
                if (!player.isCreative()) {
                    doctorPreparation = null;
                    feedback("Doctor: GM1 не удалось подтвердить. Farex не будет выдавать зелья и притворяться готовым к лечению.", "red");
                    return;
                } else {
                    int emptySlots = 0;
                    for (int slot = 0; slot < Math.min(36, player.getInventory().size()); slot++)
                        if (player.getInventory().getStack(slot).isEmpty()) emptySlots++;
                    int amount = Math.min(postPullCreativeRefillCount, Math.max(0, emptySlots - 1));
                    if (amount <= 0) {
                        doctorPreparation = null;
                        feedback("Doctor: Creative подтверждён, но нет свободных слотов для запаса Regeneration II.", "yellow");
                        return;
                    }
                    prep.potionsBeforeGive = countStrongRegenerationSplashPotions(player);
                    prep.refillStartedAt = now;
                    prep.refillStarted = true;
                    mc.getNetworkHandler().sendChatCommand("give @s minecraft:splash_potion[minecraft:potion_contents={custom_effects:[{id:\"minecraft:regeneration\",amplifier:1,duration:2147483647}]}] " + amount);
                    feedback("Doctor: заполняю запас взрывной Регенерации II с увеличенной длительностью (" + amount + " шт.).", "aqua");
                    return;
                }
            } else {
                prep.targetMode = prep.targets.get(prep.targetIndex);
                prep.candidates = doctorModeCandidates(prep.targetMode, prep.serverHash);
                prep.candidateIndex = 0;
                prep.lastCommand = null;
                prep.nextAttemptAt = 0L;
            }
        }

        if (prep.targetMode == null) return;
        if (prep.lastCommand == null && prep.targetMode.equals(currentGameModeCommand(player))) {
            // Already in this mode: that does not prove a candidate command works.
            prep.targetIndex++;
            prep.targetMode = null;
            prep.candidates = List.of();
            prep.candidateIndex = 0;
            prep.nextAttemptAt = now + 250L;
            return;
        }
        if (prep.lastCommand != null && !Objects.equals(prep.modeBeforeCommand, prep.targetMode)
                && prep.targetMode.equals(currentGameModeCommand(player))) {
            String root = prep.lastCommand.contains(" ")
                    ? prep.lastCommand.substring(0, prep.lastCommand.indexOf(' ')) : prep.lastCommand;
            if ("creative".equals(prep.targetMode)) {
                creativeCommandHint = root;
                creativeCommandHintServerHash = prep.serverHash;
                creativeModeCommandHint = prep.lastCommand;
                creativeModeCommandHintServerHash = prep.serverHash;
                creativeModePreviouslyObserved = true;
                creativeModeKnownServerHash = prep.serverHash;
                feedback("Doctor: команда GM1 подтверждена: /" + prep.lastCommand, "green");
            } else {
                survivalCommandHint = prep.lastCommand;
                survivalCommandHintServerHash = prep.serverHash;
                creativeCommandHint = root;
                creativeCommandHintServerHash = prep.serverHash;
                feedback("Doctor: команда GM0 подтверждена: /" + prep.lastCommand, "green");
            }
            savePersistentSettings();
            publishCreativeCommandHint(root);
            prep.targetIndex++;
            prep.targetMode = null;
            prep.lastCommand = null;
            prep.candidates = List.of();
            prep.candidateIndex = 0;
            prep.nextAttemptAt = now + 500L;
            return;
        }
        if (now < prep.nextAttemptAt) return;
        if (prep.candidateIndex >= prep.candidates.size()) {
            String failedMode = prep.targetMode;
            feedback("Doctor: не удалось подтвердить команду режима " + failedMode + ". Перехожу к следующей проверке.", "yellow");
            prep.targetIndex++;
            prep.targetMode = null;
            prep.lastCommand = null;
            prep.candidates = List.of();
            prep.candidateIndex = 0;
            prep.nextAttemptAt = now + 500L;
            return;
        }
        String command = prep.candidates.get(prep.candidateIndex++);
        prep.lastCommand = command;
        prep.modeBeforeCommand = currentGameModeCommand(player);
        prep.nextAttemptAt = now + 1400L;
        mc.getNetworkHandler().sendChatCommand(command);
        feedback("Doctor проверяет /" + command + "...", "aqua");
    }

    private static void startPostRescueHealing(String targetName) {
        MinecraftClient mc = MinecraftClient.getInstance();
        lastDoctorResult = null;
        if (mc == null || mc.player == null || targetName == null || targetName.isBlank()) {
            lastDoctorResult = "Doctor не запущен: отсутствует Host или имя спасённого игрока.";
            if ("HOST".equalsIgnoreCase(doctorLastRescuedOwner)) doctorAutoRescueSuppressed = true;
            doctorDuplicateBlockUntil = System.currentTimeMillis() + 15_000L;
            return;
        }
        if (healingTask != null) finishPostRescueHealing(mc, "Предыдущее лечение завершено перед новым спасением.");
        if (!reserveEmptyHealingHand(mc, false)) {
            lastDoctorResult = "Doctor не запущен: не удалось безопасно освободить ведущую руку.";
            if ("HOST".equalsIgnoreCase(doctorLastRescuedOwner)) doctorAutoRescueSuppressed = true;
            doctorDuplicateBlockUntil = System.currentTimeMillis() + 15_000L;
            feedback("Лечение пропущено: не удалось безопасно освободить ведущую руку.", "red");
            return;
        }
        UUID targetUuid = null;
        if (mc.world != null) {
            for (PlayerEntity candidate : mc.world.getPlayers()) {
                if (candidate.getGameProfile().name().equalsIgnoreCase(targetName)) {
                    targetUuid = candidate.getUuid();
                    break;
                }
            }
        }
        healingTask = new HealingTask(targetName, targetUuid, mc.player);
        feedback("Проверяю здоровье именно спасённого игрока " + targetName + " и наличие зелий Регенерации II...", "aqua");
    }

    private static RescueNavigation planHealingApproach(MinecraftClient mc, HealingTask task, PlayerEntity target,
                                                              double maxStep) {
        ClientPlayerEntity host = mc == null ? null : mc.player;
        if (host == null || mc.world == null || target == null) return null;
        Vec3d origin = host.getEntityPos();
        Vec3d destination = target.getEntityPos();
        double distance = origin.distanceTo(destination);
        double dy = destination.y - origin.y;
        boolean finalApproach = distance <= maxStep + 6.0 && Math.abs(dy) <= 6.0;
        Vec3d waypoint = destination;
        if (!finalApproach) {
            double move = Math.min(maxStep, Math.max(0.0, distance - 5.5));
            double factor = distance <= 0.001 ? 0.0 : move / distance;
            double vertical = Math.max(-4.0, Math.min(4.0, dy * factor));
            waypoint = new Vec3d(origin.x + (destination.x - origin.x) * factor,
                    origin.y + vertical, origin.z + (destination.z - origin.z) * factor);
        }
        BlockPos center = BlockPos.ofFloored(waypoint);
        List<BlockPos> goals = new ArrayList<>();
        for (Direction direction : List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST)) {
            for (int offsetY : new int[]{0, 1, -1}) {
                BlockPos candidate = center.offset(direction).add(0, offsetY, 0);
                if (!canStandAt(mc.world, candidate) || goals.contains(candidate)) continue;
                if (finalApproach && (Vec3d.ofCenter(candidate).distanceTo(destination) > 6.0
                        || !canSeePlayerFrom(mc.world, host, candidate, target))) continue;
                goals.add(candidate.toImmutable());
            }
        }
        if (goals.isEmpty()) return null;
        List<BlockPos> path = findRescuePath(mc.world, host, host.getBlockPos(), goals, task.approachBlockedDoors);
        if (path.isEmpty()) return null;
        RescueNavigation nav = new RescueNavigation(
                new RescueRequest(task.targetName, target.getBlockPos(), "Post-Pull Healing approach"),
                origin, host.getBlockPos().toImmutable(), mc.world.getRegistryKey(),
                host.getYaw(), host.getPitch(), goals, path, false);
        nav.blockedDoors.addAll(task.approachBlockedDoors);
        return nav;
    }

    /** Move only through the existing safe A* graph; never break blocks or mutate inventory while approaching. */
    private static boolean tickHealingApproach(MinecraftClient mc, HealingTask task, PlayerEntity target, long now) {
        ClientPlayerEntity host = mc == null ? null : mc.player;
        if (host == null || mc.world == null || target == null) return false;
        // Splash potions are thrown at the player directly. At throwing range do not
        // force an A* approach just because a block ray misses the player's eye point.
        if (host.getEntityPos().distanceTo(target.getEntityPos()) <= 6.5) {
            task.approachStartedAt = 0L;
            task.approachReplans = 0;
            if (task.approachNavigation != null) releaseReturnKeys(mc);
            task.approachNavigation = null;
            task.approachTargetPosition = null;
            task.approachReplans = 0;
            task.approachBlockedDoors.clear();
            return false;
        }
        boolean targetMoved = task.approachTargetPosition == null
                || task.approachTargetPosition.squaredDistanceTo(target.getEntityPos()) > 4.0;
        RescueNavigation nav = task.approachNavigation;
        if (nav == null || targetMoved || nav.path.isEmpty() || nav.pathIndex >= nav.path.size()) {
            if (nav != null) task.approachBlockedDoors.addAll(nav.blockedDoors);
            nav = null;
            for (double step : new double[]{18.0, 12.0, 6.0}) {
                nav = planHealingApproach(mc, task, target, step);
                if (nav != null) break;
            }
            task.approachTargetPosition = target.getEntityPos();
            task.approachNavigation = nav;
            if (nav == null) {
                releaseReturnKeys(mc);
                if (task.approachStartedAt == 0L) task.approachStartedAt = now;
                if (now - task.approachStartedAt >= 45_000L) {
                    finishPostRescueHealing(mc, "Не удалось найти безопасный маршрут к игроку " + task.targetName
                            + " за 45 секунд. Лечение не подтверждено; блоки не разрушались.");
                    return true;
                }
                task.nextApproachRetryAt = now + 1000L;
                if (!task.approachAnnounced) {
                    feedback("Игрок далеко. Ищу безопасный маршрут для подхода перед лечением...", "yellow");
                    task.approachAnnounced = true;
                }
                task.nextActionAt = Math.max(task.nextActionAt, now + 1000L);
                return true;
            }
            if (!task.approachAnnounced) {
                feedback("Игрок далеко. Подхожу по безопасному маршруту для лечения...", "aqua");
                task.approachAnnounced = true;
            }
        }
        nav = task.approachNavigation;
        if (nav == null || nav.pathIndex >= nav.path.size()) return true;
        BlockPos waypoint = nav.path.get(nav.pathIndex);
        int blockedDoorCount = nav.blockedDoors.size();
        boolean doorHandled = openDoorOnPath(mc, nav, waypoint);
        task.approachBlockedDoors.addAll(nav.blockedDoors);
        if (nav.blockedDoors.size() > blockedDoorCount) {
            task.approachNavigation = null;
            releaseReturnKeys(mc);
            return true;
        }
        if (doorHandled) return true;
        Vec3d currentPosition = host.getEntityPos();
        if (nav.lastProgressPosition == null || currentPosition.squaredDistanceTo(nav.lastProgressPosition) >= 0.005) {
            nav.lastProgressPosition = currentPosition;
            nav.stuckTicks = 0;
        } else if (++nav.stuckTicks >= 30) {
            task.approachBlockedDoors.addAll(nav.blockedDoors);
            task.approachNavigation = null;
            releaseReturnKeys(mc);
            if (task.approachStartedAt == 0L) task.approachStartedAt = now;
            if (now - task.approachStartedAt >= 45_000L) {
                finishPostRescueHealing(mc, "Не удалось безопасно подойти к игроку " + task.targetName
                        + " после повторных перестроений за 45 секунд.");
                return true;
            }
            task.nextApproachRetryAt = now + 1000L;
            task.nextActionAt = now + 1000L;
            return true;
        }
        Vec3d waypointCenter = new Vec3d(waypoint.getX() + 0.5, waypoint.getY(), waypoint.getZ() + 0.5);
        double dx = waypointCenter.x - host.getX();
        double dz = waypointCenter.z - host.getZ();
        if (dx * dx + dz * dz < 0.01 && Math.abs(waypointCenter.y - host.getY()) < 0.25) {
            nav.pathIndex++;
            task.approachReplans = 0;
            releaseReturnKeys(mc);
            if (nav.pathIndex >= nav.path.size()) task.approachNavigation = null;
            return true;
        }
        aimHorizontallyAt(host, waypointCenter);
        mc.options.forwardKey.setPressed(true);
        mc.options.sprintKey.setPressed(false);
        mc.options.jumpKey.setPressed(waypoint.getY() > host.getBlockPos().getY()
                || host.horizontalCollision || (host.isTouchingWater() && waypoint.getY() > host.getBlockPos().getY()));
        return true;
    }

    private static boolean tickPostRescueHealing(MinecraftClient mc) {
        HealingTask task = healingTask;
        ClientPlayerEntity host = mc == null ? null : mc.player;
        if (task == null) return true;
        long now = System.currentTimeMillis();
        if (host == null || mc.world == null || mc.interactionManager == null || !host.isAlive()) {
            finishPostRescueHealing(mc, "Лечение остановлено: Host недоступен."); return true;
        }
        if (task.stopAfterScreenCloseMessage != null) {
            if (mc.currentScreen != null || host.currentScreenHandler != host.playerScreenHandler) {
                if (task.approachNavigation != null) releaseReturnKeys(mc);
                return false;
            }
            finishPostRescueHealing(mc, task.stopAfterScreenCloseMessage);
            return healingTask == null;
        }
        if (mc.currentScreen != null || host.currentScreenHandler != host.playerScreenHandler) {
            if (task.approachNavigation != null) releaseReturnKeys(mc);
            return false;
        }
        if (task.creativeSuggestionsPending) {
            if (now - task.creativeSuggestionsStartedAt > 4000L) {
                task.creativeSuggestionsPending = false; task.creativeCompletionId = -1;
                task.creativeProbeAttempted = true;
                task.creativeRefillPending = false;
                feedback("Сервер не ответил на проверку TAB-команд Creative. Пополнение пропущено.", "yellow");
                if (task.postHealingRefillInProgress) {
                    finishPostRescueHealing(mc, task.postHealingFinishMessage + " Сервер не ответил на проверку Creative.");
                    return healingTask == null;
                }
            } else return false;
        }
        if (task.modeSwitchTarget != null) {
            if (tickHealingModeSwitch(mc, task, now)) return false;
            if (healingTask != task) return true;
        }
        PlayerEntity target = task.targetUuid == null ? null
                : mc.world.getPlayers().stream().filter(p -> p.getUuid().equals(task.targetUuid)).findFirst().orElse(null);
        if (target == null && task.targetUuid == null) {
            target = mc.world.getPlayers().stream()
                    .filter(p -> p.getGameProfile().name().equalsIgnoreCase(task.targetName))
                    .findFirst().orElse(null);
            if (target != null) task.targetUuid = target.getUuid();
        }
        if (target == null) {
            // Stasis/pull transitions can unload the player entity for several seconds.
            // Keep checking the exact UUID/name instead of treating a short absence as failure.
            if (task.targetUnavailableSince == 0L) task.targetUnavailableSince = now;
            if (now - task.lastTargetLookupAt >= 1000L) {
                task.lastTargetLookupAt = now;
                if (now - task.targetUnavailableSince >= 45_000L) {
                    finishPostRescueHealing(mc, "Спасённый игрок " + task.targetName
                            + " не появился в мире за 45 секунд. Лечение не подтверждено.");
                    return healingTask == null;
                }
                if (!task.approachAnnounced) {
                    feedback("Игрок временно недоступен после телепортации. Повторно проверяю его появление каждую секунду...", "yellow");
                    task.approachAnnounced = true;
                }
                for (ClientPeer peer : PEERS.values()) if (peer.name.equalsIgnoreCase(task.targetName)
                        && now - peer.lastHealthQueryAt >= 1000L) {
                    peer.lastHealthQueryAt = now;
                    try { peer.connection.writeLine("HEALTH?"); } catch (Exception ignored) { }
                    break;
                }
            }
            return false;
        }
        task.targetUnavailableSince = 0L;
        task.lastTargetLookupAt = now;
        float reportedHealth = -1.0f;
        float reportedMax = -1.0f;
        boolean connectedDoctorClient = false;
        for (ClientPeer peer : PEERS.values()) if (peer.name.equalsIgnoreCase(task.targetName)) {
            connectedDoctorClient = true;
            if (task.healthQueryStartedAt == 0L) task.healthQueryStartedAt = now;
            if (peer.lastDoctorHealthAt > 0L && now - peer.lastDoctorHealthAt <= 3000L) {
                reportedHealth = peer.doctorHealth;
                reportedMax = peer.doctorMaxHealth;
            }
            if (now - peer.lastHealthQueryAt >= 1000L) {
                peer.lastHealthQueryAt = now;
                try { peer.connection.writeLine("HEALTH?"); } catch (Exception ignored) { }
            }
            break;
        }
        // Prefer the rescued Client's live health report: the Host's remote entity
        // snapshot can lag during dimension/stasis transitions and after splash hits.
        if (connectedDoctorClient && reportedHealth < 0.0f
                && task.healthQueryStartedAt > 0L && now - task.healthQueryStartedAt < 5000L)
            return false;
        float maxHealth = reportedMax > 0.0f ? reportedMax : target.getMaxHealth();
        task.lastKnownMaxHealth = maxHealth;
        float currentTargetHealth = reportedHealth >= 0.0f ? reportedHealth : target.getHealth();
        if (task.lastObservedTargetHealth < 0.0f) {
            task.lastObservedTargetHealth = currentTargetHealth;
        } else if (currentTargetHealth > task.lastObservedTargetHealth + 0.1f) {
            task.lastObservedTargetHealth = currentTargetHealth;
            task.lastHealthProgressAt = now;
        } else if (currentTargetHealth < task.lastObservedTargetHealth - 0.1f) {
            task.lastObservedTargetHealth = currentTargetHealth;
        }
        float healingGoal = maxHealth * 0.90f;
        if (currentTargetHealth >= healingGoal && !task.postHealingRefillInProgress) {
            task.allowPostHealingRefill = true;
            finishPostRescueHealing(mc, "Doctor: здоровье " + task.targetName + " подтверждено на уровне "
                    + String.format(Locale.ROOT, "%.1f", currentTargetHealth) + "/"
                    + String.format(Locale.ROOT, "%.1f", maxHealth) + " HP (цель 90%, по актуальному отчёту клиента).");
            return healingTask == null;
        }
        if (!task.postHealingRefillInProgress && task.throwsUsed >= postPullHealingMaxThrows) {
            if (task.threwPotion && postPullCreativeRefillEnabled && mc.getNetworkHandler() != null) {
                task.resumeHealingAfterRefill = true;
                task.creativePhaseAfterRefillMode = "survival";
                task.creativeRefillPending = true;
                task.throwsUsed = 0;
                feedback("Партия зелий израсходована, но цель 90% ещё не достигнута. Пополняю запас и продолжаю лечение.", "yellow");
                if (host.isCreative()) {
                    task.creativeRefillPending = false;
                    requestCreativePotionRefill(mc, task, now);
                } else {
                    beginHealingModeSwitch(mc, task, "creative");
                }
                return false;
            }
            finishPostRescueHealing(mc, "Doctor не смог достичь 90% HP: запас лечебных зелий исчерпан или пополнение отключено.");
            return healingTask == null;
        }
        if (!task.postHealingRefillInProgress && task.threwPotion
                && now - task.lastHealthProgressAt > postPullHealingTimeoutMillis) {
            finishPostRescueHealing(mc, "Doctor остановлен: здоровье " + task.targetName
                    + " не увеличивалось " + (postPullHealingTimeoutMillis / 1000L) + " секунд. Цель 90% не подтверждена.");
            return healingTask == null;
        }
        if (now < task.nextActionAt) return false;
        boolean selfHealing = target.getUuid().equals(host.getUuid());
        double distance = selfHealing ? 0.0 : host.getEntityPos().distanceTo(target.getEntityPos());
        if (!selfHealing && distance > 6.5) {
            if (tickHealingApproach(mc, task, target, now)) return healingTask == null;
        } else {
            if (task.approachNavigation != null) releaseReturnKeys(mc);
            task.approachNavigation = null;
            task.approachTargetPosition = null;
            task.approachReplans = 0;
            task.approachBlockedDoors.clear();
        }
        if (task.creativePhase != 0) {
            if (task.creativePhase == 1) {
                if (host.isCreative()) {
                    if (!task.creativeHintPublished && task.creativeCommandUsed != null) {
                        publishCreativeCommandHint(task.creativeCommandUsed);
                        task.creativeHintPublished = true;
                    }
                    requestCreativePotionRefill(mc, task, now);
                } else if (now - task.creativePhaseStartedAt > 3500L) {
                    task.creativePhase = 0; task.creativeProbeAttempted = true;
                    task.creativeRefillPending = false;
                    feedback("Сервер не подтвердил Creative — продолжаю без автоматического пополнения.", "yellow");
                    if (task.postHealingRefillInProgress)
                        finishPostRescueHealing(mc, task.postHealingFinishMessage + " Creative не подтверждён.");
                }
                return false;
            }
            if (task.creativePhase == 2) {
                if (countRegenerationThrowPotions(host) > task.potionCountBeforeGive) {
                    if (!reserveEmptyHealingHand(mc, true)) {
                        finishPostRescueHealing(mc, "Пополнение прошло, но не удалось сохранить пустую ведущую руку. Броски отменены.");
                        return true;
                    }
                    String returnMode = task.creativePhaseAfterRefillMode == null
                            ? "survival" : task.creativePhaseAfterRefillMode;
                    task.creativePhase = 0;
                    task.creativeProbeAttempted = true;
                    if (!returnMode.equals(currentGameModeCommand(host))) {
                        beginHealingModeSwitch(mc, task, returnMode);
                        task.creativePhase = 3;
                        task.creativePhaseStartedAt = now;
                        return false;
                    }
                    if (task.postHealingRefillInProgress) {
                        finishPostRescueHealing(mc, task.postHealingFinishMessage);
                        return healingTask == null;
                    }
                    if (task.resumeHealingAfterRefill) {
                        task.resumeHealingAfterRefill = false;
                        task.throwsUsed = 0;
                        task.creativeProbeAttempted = false;
                        task.nextActionAt = now + 900L;
                        feedback("Запас пополнен. Продолжаю лечение до достижения 90% HP.", "green");
                        return false;
                    }
                    feedback("Зелья получены. Возврат в режим " + returnMode + " подтверждён.", "green");
                    return false;
                }
                if (now - task.creativePhaseStartedAt > 3500L) {
                    String returnMode = task.creativePhaseAfterRefillMode == null
                            ? "survival" : task.creativePhaseAfterRefillMode;
                    task.creativePhase = 0;
                    task.creativeProbeAttempted = true;
                    task.creativeRefillPending = false;
                    feedback("Сервер не подтвердил выдачу лечебных зелий через /give.", "yellow");
                    if (!returnMode.equals(currentGameModeCommand(host))) {
                        beginHealingModeSwitch(mc, task, returnMode);
                        task.creativePhase = 3;
                        task.creativePhaseStartedAt = now;
                        return false;
                    }
                    if (task.postHealingRefillInProgress) {
                        finishPostRescueHealing(mc, task.postHealingFinishMessage + " Выдача зелий не подтверждена.");
                        return healingTask == null;
                    }
                }
                return false;
            }
            if (task.creativePhase == 3) {
                if (task.modeSwitchTarget != null) return false;
                if (task.postHealingRefillInProgress)
                    finishPostRescueHealing(mc, task.postHealingFinishMessage);
                else if (task.resumeHealingAfterRefill) {
                    task.resumeHealingAfterRefill = false;
                    task.throwsUsed = 0;
                    task.creativeProbeAttempted = false;
                    task.creativePhase = 0;
                    task.nextActionAt = now + 900L;
                    feedback("Возврат в Survival подтверждён. Продолжаю лечение до 90% HP.", "green");
                } else task.creativePhase = 0;
                return healingTask == null;
            }
        }
        int potionSlot = findRegenerationThrowPotion(host);
        if (potionSlot < 0 && postPullCreativeRefillEnabled && !task.creativeProbeAttempted) {
            task.creativeProbeAttempted = true;
            if (mc.getNetworkHandler() != null) {
                task.creativePhaseStartedAt = now;
                task.creativePhaseAfterRefillMode = "survival";
                task.creativeRefillPending = true;
                if (host.isCreative()) {
                    task.creativeRefillPending = false;
                    requestCreativePotionRefill(mc, task, now);
                } else {
                    beginHealingModeSwitch(mc, task, "creative");
                }
                return false;
            }
        }
        if (potionSlot < 0) {
            task.allowPostHealingRefill = task.threwPotion;
            finishPostRescueHealing(mc, task.threwPotion ? "Запас зелий Регенерации II закончился до полного восстановления " + task.targetName + "." : "Не найдено бросаемых зелий Регенерации; лечение пропущено.");
            return healingTask == null;
        }
        int hotbarSlot = potionSlot;
        if (potionSlot >= 9) {
            if (task.swappedHotbarSlot < 0) {
                int emptySlot = -1;
                for (int slot = 0; slot < 9; slot++) if (host.getInventory().getStack(slot).isEmpty()) { emptySlot = slot; break; }
                task.swappedHotbarSlot = emptySlot >= 0 ? emptySlot : task.originalSlot;
                task.displacedHotbarStack = host.getInventory().getStack(task.swappedHotbarSlot).copy();
            }
            hotbarSlot = task.swappedHotbarSlot;
            mc.interactionManager.clickSlot(host.playerScreenHandler.syncId, potionSlot, hotbarSlot, SlotActionType.SWAP, host);
            task.lastSwappedInventorySlot = potionSlot;
        }
        host.getInventory().setSelectedSlot(hotbarSlot);
        Vec3d targetBody = target.getEntityPos().add(0.0, Math.max(0.35, target.getHeight() * 0.50), 0.0);
        aimAt(host, targetBody);
        if (!Objects.equals(task.aimSyncTargetUuid, target.getUuid())) {
            task.aimSyncTargetUuid = target.getUuid();
            task.aimSyncTicks = 0;
        }
        // Keep the exact target centered for several client ticks so the updated
        // rotation reaches the server before the splash-potion interaction packet.
        if (++task.aimSyncTicks < 4) return false;
        // Hold the potion in the main hand for the mode transition, but do not
        // throw until the server has actually confirmed Survival.
        if (!"survival".equals(currentGameModeCommand(host))) {
            task.aimSyncTicks = 0;
            beginHealingModeSwitch(mc, task, "survival");
            if (task.modeSwitchTarget != null) tickHealingModeSwitch(mc, task, now);
            return false;
        }
        var result = mc.interactionManager.interactItem(host, Hand.MAIN_HAND);
        task.aimSyncTicks = 0;
        // Splash potions require a brief main-hand action in vanilla. Return immediately
        // to the protocol's reserved empty hand slot after the interaction is sent.
        host.getInventory().setSelectedSlot(Math.max(0, Math.min(8, task.originalSlot)));
        if (result.isAccepted()) {
            task.throwsUsed++;
            task.threwPotion = true;
            task.lastThrowFeedbackAt = now;
            task.nextActionAt = now + 2200L;
            feedback("Doctor: бросок зелья Регенерации II отправлен в сторону " + task.targetName
                    + " (" + task.throwsUsed + "/" + postPullHealingMaxThrows + "). Проверяю фактическое изменение HP.", "aqua");
        } else {
            task.nextActionAt = now + 900L;
            if (task.throwsUsed == 0 && now - task.startedAt > 7000L)
                finishPostRescueHealing(mc, "Сервер отклонил бросок лечебного зелья для " + task.targetName + ".");
        }
        return healingTask == null;
    }

    private static int countEmptyMainInventorySlots(ClientPlayerEntity player) {
        int empty = 0;
        for (int slot = 0; slot < Math.min(36, player.getInventory().size()); slot++)
            if (player.getInventory().getStack(slot).isEmpty()) empty++;
        return empty;
    }

    private static void publishCreativeCommandHint(String command) {
        RelayHostTransport relay = relayHostTransport;
        String scope = relayServerScopeHash();
        MinecraftClient mc = MinecraftClient.getInstance();
        String serverHash = pearlServerFingerprint(mc);
        if (relay == null || hostRelayRoom == null || scope == null || serverHash == null
                || command == null || !command.matches("[a-z0-9_]{1,32}")) return;
        String payload = "AFP_CREATIVE_HINT_V1|" + System.currentTimeMillis() + "|" + scope
                + "|" + serverHash + "|" + command;
        relay.publishGlobalEvent(UUID.randomUUID().toString().replace("-", ""), payload);
    }

    private static void requestCreativeModeSuggestions(MinecraftClient mc, HealingTask task) {
        if (mc == null || mc.getNetworkHandler() == null || task == null) {
            if (task != null) task.creativeProbeAttempted = true;
            feedback("Нет соединения для безопасной проверки Creative-команд.", "yellow");
            return;
        }
        task.creativeSuggestionsPending = true;
        task.creativeSuggestionsStartedAt = System.currentTimeMillis();
        task.creativeSuggestionStage = 1;
        task.creativeCommandCandidates.clear();
        task.creativeCandidateIndex = 0;
        int id = ++commandCompletionSequence;
        if (id == 0) id = ++commandCompletionSequence;
        task.creativeCompletionId = id;
        try {
            mc.getNetworkHandler().sendPacket(new RequestCommandCompletionsC2SPacket(id, "/"));
            feedback("Проверяю доступные серверные TAB-команды для Creative-пополнения. Непредложенные команды отправляться не будут.", "aqua");
        } catch (Exception ignored) {
            task.creativeSuggestionsPending = false; task.creativeCompletionId = -1;
            task.creativeProbeAttempted = true;
            task.creativeRefillPending = false;
            feedback("Не удалось получить список серверных команд. Creative-пополнение пропущено.", "yellow");
            if (task.postHealingRefillInProgress)
                finishPostRescueHealing(mc, task.postHealingFinishMessage + " Не удалось проверить Creative-команды.");
        }
    }

    private static void requestCreativeArgumentSuggestions(MinecraftClient mc, HealingTask task) {
        while (task.creativeCandidateIndex < task.creativeCommandCandidates.size()) {
            String command = task.creativeCommandCandidates.get(task.creativeCandidateIndex);
            int id = ++commandCompletionSequence;
            if (id == 0) id = ++commandCompletionSequence;
            task.creativeCompletionId = id;
            task.creativeSuggestionStage = 2;
            task.creativeSuggestionsStartedAt = System.currentTimeMillis();
            try {
                mc.getNetworkHandler().sendPacket(new RequestCommandCompletionsC2SPacket(id, "/" + command + " "));
                return;
            } catch (Exception ignored) { task.creativeCandidateIndex++; }
        }
        task.creativeSuggestionsPending = false;
        task.creativeCompletionId = -1;
        task.creativeProbeAttempted = true;
        task.creativeRefillPending = false;
        feedback("Сервер не предложил Creative как аргумент доступной команды. Пополнение пропущено.", "yellow");
        if (task.postHealingRefillInProgress)
            finishPostRescueHealing(mc, task.postHealingFinishMessage + " Сервер не предложил Creative как аргумент.");
    }

    public static void onServerCreativeSuggestions(int completionId, Suggestions suggestions) {
        HealingTask task = healingTask;
        if (task == null || !task.creativeSuggestionsPending || completionId != task.creativeCompletionId) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        mc.execute(() -> {
            if (healingTask != task || !task.creativeSuggestionsPending || completionId != task.creativeCompletionId
                    || mc.getNetworkHandler() == null || mc.player == null) return;
            if (task.creativeSuggestionStage == 1) {
                Set<String> roots = new HashSet<>();
                if (suggestions != null) for (var suggestion : suggestions.getList()) {
                    String value = suggestion.getText().trim().toLowerCase(Locale.ROOT);
                    if (value.startsWith("/")) value = value.substring(1);
                    int space = value.indexOf(' ');
                    if (space >= 0) value = value.substring(0, space);
                    if (value.equals("gamemode") || value.equals("gm")) roots.add(value);
                }
                String hint = creativeCommandHint;
                if (hint != null && Set.of("gamemode", "gm").contains(hint)
                        && Objects.equals(creativeCommandHintServerHash, pearlServerFingerprint(mc))
                        && roots.contains(hint)) task.creativeCommandCandidates.add(hint);
                if (roots.contains("gamemode") && !task.creativeCommandCandidates.contains("gamemode")) task.creativeCommandCandidates.add("gamemode");
                if (roots.contains("gm") && !task.creativeCommandCandidates.contains("gm")) task.creativeCommandCandidates.add("gm");
                task.creativeCandidateIndex = 0;
                if (task.creativeCommandCandidates.isEmpty()) {
                    task.creativeSuggestionsPending = false; task.creativeCompletionId = -1;
                    task.creativeProbeAttempted = true;
                    task.creativeRefillPending = false;
                    feedback("Сервер не предложил /gamemode или /gm. Creative-пополнение пропущено.", "yellow");
                    if (task.postHealingRefillInProgress)
                        finishPostRescueHealing(mc, task.postHealingFinishMessage + " Creative-команда не найдена в TAB-подсказках.");
                } else requestCreativeArgumentSuggestions(mc, task);
                return;
            }
            String command = task.creativeCommandCandidates.get(task.creativeCandidateIndex);
            String modeArgument = suggestions == null ? null : suggestions.getList().stream()
                    .map(value -> value.getText().trim().toLowerCase(Locale.ROOT))
                    .filter(value -> value.equals("creative") || value.equals("1"))
                    .findFirst().orElse(null);
            if (modeArgument != null) {
                task.creativeSuggestionsPending = false; task.creativeCompletionId = -1;
                task.creativeCommandAttempted = true;
                task.creativeCommandUsed = command;
                creativeCommandHint = command;
                creativeCommandHintServerHash = pearlServerFingerprint(mc);
                creativeModeCommandHint = command + " " + modeArgument;
                creativeModeCommandHintServerHash = creativeCommandHintServerHash;
                savePersistentSettings();
                task.creativePhase = 1;
                task.creativePhaseStartedAt = System.currentTimeMillis();
                mc.getNetworkHandler().sendChatCommand(creativeModeCommandHint);
                feedback("Сервер предложил /" + creativeModeCommandHint + ". Проверяю фактическую смену режима; до подтверждения инвентарь не изменяю.", "aqua");
            } else {
                task.creativeCandidateIndex++;
                requestCreativeArgumentSuggestions(mc, task);
            }
        });
    }

    private static void requestCreativePotionRefill(MinecraftClient mc, HealingTask task, long now) {
        ClientPlayerEntity player = mc == null ? null : mc.player;
        if (player == null || mc.getNetworkHandler() == null) { task.creativePhase = 0; return; }
        int emptySlots = countEmptyMainInventorySlots(player);
        // Keep one empty slot reserved for the main hand even if /give inserts the
        // first potion into the selected hotbar slot.
        if (emptySlots <= 1) {
            int discardSlot = findLowestValueDiscardSlot(player, player.getInventory().getSelectedSlot());
            if (discardSlot >= 0) {
                float originalYaw = player.getYaw();
                player.setYaw(originalYaw + 90.0f);
                mc.interactionManager.clickSlot(player.playerScreenHandler.syncId,
                        inventoryIndexToHandlerSlot(discardSlot), 1, SlotActionType.THROW, player);
                player.setYaw(originalYaw);
                lastSmartInventoryAction = System.currentTimeMillis();
                emptySlots = countEmptyMainInventorySlots(player);
                feedback("Smart Inventory: освободил дополнительный слот под лечебное зелье, сохранив пустую ведущую руку.", "yellow");
            }
        }
        int amount = Math.min(postPullCreativeRefillCount, Math.max(0, emptySlots - 1));
        if (amount <= 0) {
            feedback("Creative разрешён, но нет свободного места для зелий с сохранением пустой ведущей руки.", "yellow");
            task.creativeRefillPending = false;
            String returnMode = task.creativePhaseAfterRefillMode == null
                    ? "survival" : task.creativePhaseAfterRefillMode;
            task.creativePhase = 0;
            if (!returnMode.equals(currentGameModeCommand(player))) {
                beginHealingModeSwitch(mc, task, returnMode);
                task.creativePhase = 3;
                task.creativePhaseStartedAt = now;
            } else if (task.postHealingRefillInProgress) {
                finishPostRescueHealing(mc, task.postHealingFinishMessage + " Свободного места для пополнения не нашлось.");
            }
            return;
        }
        task.potionCountBeforeGive = countRegenerationThrowPotions(player);
        mc.getNetworkHandler().sendChatCommand("give @s minecraft:splash_potion[minecraft:potion_contents={custom_effects:[{id:\"minecraft:regeneration\",amplifier:1,duration:2147483647}]}] " + amount);
        task.creativePhase = 2; task.creativePhaseStartedAt = now;
        feedback("Запрашиваю взрывные зелья Регенерации II с увеличенной длительностью...", "aqua");
    }

    private static int countStrongRegenerationSplashPotions(ClientPlayerEntity player) {
        if (player == null) return 0;
        int total = 0;
        for (int slot = 0; slot < Math.min(36, player.getInventory().size()); slot++) {
            ItemStack stack = player.getInventory().getStack(slot);
            if (isDoctorThrowPotion(stack)) total += stack.getCount();
        }
        return total;
    }

    private static boolean isDoctorThrowPotion(ItemStack stack) {
        if (stack.isEmpty() || !stack.isOf(Items.SPLASH_POTION)) return false;
        PotionContentsComponent contents = stack.get(DataComponentTypes.POTION_CONTENTS);
        if (contents == null) return false;
        for (StatusEffectInstance effect : contents.getEffects()) {
            if (effect.getEffectType().equals(StatusEffects.REGENERATION) && effect.getAmplifier() >= 1)
                return true;
        }
        return false;
    }

    private static int countRegenerationThrowPotions(ClientPlayerEntity player) {
        int total = 0;
        for (int slot = 0; slot < Math.min(36, player.getInventory().size()); slot++) {
            ItemStack stack = player.getInventory().getStack(slot);
            if (isDoctorThrowPotion(stack)) total += stack.getCount();
        }
        return total;
    }

    private static int findRegenerationThrowPotion(ClientPlayerEntity player) {
        // Doctor uses only splash Regeneration II; Instant Health and weaker variants
        // are deliberately excluded so every throw follows the configured treatment.
        for (int slot = 0; slot < Math.min(36, player.getInventory().size()); slot++) {
            if (isDoctorThrowPotion(player.getInventory().getStack(slot))) return slot;
        }
        return -1;
    }

    private static void finishPostRescueHealing(MinecraftClient mc, String message) {
        HealingTask task = healingTask;
        if (task != null && mc != null && task.allowPostHealingRefill && task.threwPotion
                && !task.postHealingRefillInProgress && postPullCreativeRefillEnabled
                && mc.player != null && mc.getNetworkHandler() != null) {
            task.allowPostHealingRefill = false;
            task.postHealingRefillInProgress = true;
            task.postHealingFinishMessage = message == null ? "Лечение завершено." : message;
            task.creativePhaseAfterRefillMode = task.restoreToCreative ? "creative" : task.originalGameModeCommand;
            task.creativeRefillPending = true;
            feedback("Лечение завершено. Возвращаюсь в Creative для пополнения запаса зелий.", "aqua");
            if (mc.player.isCreative()) {
                task.creativeRefillPending = false;
                requestCreativePotionRefill(mc, task, System.currentTimeMillis());
            } else {
                beginHealingModeSwitch(mc, task, "creative");
            }
            return;
        }
        healingTask = null;
        if (task != null) {
            lastDoctorResult = message == null ? "Doctor завершил работу без итогового сообщения." : message;
            if ("HOST".equalsIgnoreCase(doctorLastRescuedOwner)) doctorAutoRescueSuppressed = true;
            doctorDuplicateBlockUntil = System.currentTimeMillis() + 15_000L;
        }
        if (task != null && mc != null) {
            if (mc.player != null && task.approachNavigation != null) releaseReturnKeys(mc);
            if (task.creativeCommandAttempted || task.survivalModeSwitchAttempted) {
                String currentMode = mc.player == null ? "unknown" : currentGameModeCommand(mc.player);
                String desiredMode = desiredHealingRestoreMode(task);
                if (mc.player == null || mc.getNetworkHandler() == null
                        || !currentMode.equals(desiredMode)) {
                    pendingHealingRestoreMode = desiredMode;
                    pendingHealingRestoreCommand = creativeRestoreCommand(task);
                    ServerInfo server = mc.getCurrentServerEntry();
                    String serverAddress = server != null && server.address != null
                            ? server.address : lastMinecraftServerAddress;
                    pendingHealingRestoreServer = serverAddress == null
                            ? "singleplayer" : serverAddress.trim().toLowerCase(Locale.ROOT);
                    pendingHealingRestoreAttempts = 0;
                    pendingHealingRestoreStartedAt = System.currentTimeMillis();
                    pendingHealingRestoreNextAt = pendingHealingRestoreStartedAt
                            + (mc.getNetworkHandler() == null ? 1000L : 1500L);
                    if (mc.getNetworkHandler() != null) {
                        mc.getNetworkHandler().sendChatCommand(pendingHealingRestoreCommand);
                        pendingHealingRestoreAttempts = 1;
                    }
                    feedback("Запросил возврат исходного режима " + pendingHealingRestoreMode
                            + ". Проверяю фактическую смену режима после восстановления соединения.", "aqua");
                }
            }
            if (mc.currentScreen == null && mc.interactionManager != null
                    && mc.player.currentScreenHandler == mc.player.playerScreenHandler
                    && task.swappedHotbarSlot >= 0 && task.lastSwappedInventorySlot >= 9) {
                ItemStack remainingPotion = mc.player.getInventory().getStack(task.swappedHotbarSlot);
                if (!remainingPotion.isEmpty()) mc.interactionManager.clickSlot(mc.player.playerScreenHandler.syncId,
                        task.lastSwappedInventorySlot, task.swappedHotbarSlot, SlotActionType.SWAP, mc.player);
                if (!task.displacedHotbarStack.isEmpty()) {
                    for (int slot = 9; slot < 36; slot++) {
                        ItemStack candidate = mc.player.getInventory().getStack(slot);
                        if (ItemStack.areItemsAndComponentsEqual(candidate, task.displacedHotbarStack)
                                && candidate.getCount() == task.displacedHotbarStack.getCount()) {
                            mc.interactionManager.clickSlot(mc.player.playerScreenHandler.syncId, slot,
                                    task.swappedHotbarSlot, SlotActionType.SWAP, mc.player);
                            break;
                        }
                    }
                }
            }
            mc.player.getInventory().setSelectedSlot(Math.max(0, Math.min(8, task.originalSlot)));
            mc.player.setYaw(task.originalYaw);
            mc.player.setPitch(task.originalPitch);
        }
        if (message != null && !message.isBlank()) feedback(message, "aqua");
    }

    private static void tickPendingHealingModeRestore(MinecraftClient mc) {
        if (pendingHealingRestoreMode == null) return;
        long now = System.currentTimeMillis();
        if (mc == null || mc.player == null || mc.getNetworkHandler() == null) {
            if (now - pendingHealingRestoreStartedAt > 120_000L) {
                feedback("Не удалось проверить возврат исходного игрового режима: соединение недоступно.", "red");
                clearPendingHealingModeRestore();
            }
            return;
        }
        ServerInfo server = mc.getCurrentServerEntry();
        String currentServer = server == null ? "singleplayer" : server.address.trim().toLowerCase(Locale.ROOT);
        if (!Objects.equals(pendingHealingRestoreServer, currentServer)) {
            feedback("Проверка возврата режима отменена: сервер изменился.", "yellow");
            clearPendingHealingModeRestore();
            return;
        }
        if (currentGameModeCommand(mc.player).equals(pendingHealingRestoreMode)) {
            feedback("Исходный игровой режим восстановлен: " + pendingHealingRestoreMode + ".", "green");
            clearPendingHealingModeRestore();
            return;
        }
        if (now < pendingHealingRestoreNextAt) return;
        if (pendingHealingRestoreAttempts >= 3) {
            feedback("Сервер не подтвердил возврат исходного режима " + pendingHealingRestoreMode
                    + ". Проверь режим вручную.", "red");
            clearPendingHealingModeRestore();
            return;
        }
        mc.getNetworkHandler().sendChatCommand(pendingHealingRestoreCommand);
        pendingHealingRestoreAttempts++;
        pendingHealingRestoreNextAt = now + 1500L;
    }

    private static void releaseRescueHoldWhenReady(String owner) {
        if (owner == null || owner.isBlank() || "HOST".equalsIgnoreCase(owner)) return;
        if (pendingHealingRestoreMode != null) {
            pendingHealingRestoreOwner = owner;
            return;
        }
        setRemoteRescueHold(owner, false);
    }

    private static void clearPendingHealingModeRestore() {
        pendingHealingRestoreMode = null;
        pendingHealingRestoreCommand = null;
        pendingHealingRestoreServer = null;
        pendingHealingRestoreAttempts = 0;
        pendingHealingRestoreNextAt = 0L;
        pendingHealingRestoreStartedAt = 0L;
        if (pendingHealingRestoreOwner != null) {
            setRemoteRescueHold(pendingHealingRestoreOwner, false);
            pendingHealingRestoreOwner = null;
        }
    }

    private static void aimHorizontallyAt(ClientPlayerEntity player, Vec3d target) {
        double dx = target.x - player.getX();
        double dz = target.z - player.getZ();
        player.setYaw((float)(Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
        player.setPitch(0.0f);
    }

    private static void aimAt(ClientPlayerEntity player, Vec3d target) {
        Vec3d eye = player.getEyePos();
        double dx = target.x - eye.x, dy = target.y - eye.y, dz = target.z - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        player.setYaw((float)(Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
        player.setPitch((float)-Math.toDegrees(Math.atan2(dy, horizontal)));
    }

    private static boolean canStandAt(World world, BlockPos feet) {
        BlockState feetState = world.getBlockState(feet);
        BlockState headState = world.getBlockState(feet.up());
        BlockState floorState = world.getBlockState(feet.down());
        if (feetState.isOf(Blocks.LAVA) || headState.isOf(Blocks.LAVA)
                || feetState.isOf(Blocks.FIRE) || headState.isOf(Blocks.FIRE)
                || feetState.isOf(Blocks.SOUL_FIRE) || headState.isOf(Blocks.SOUL_FIRE)
                || feetState.isOf(Blocks.POWDER_SNOW) || headState.isOf(Blocks.POWDER_SNOW)
                || floorState.isOf(Blocks.MAGMA_BLOCK) || floorState.isOf(Blocks.CAMPFIRE)
                || floorState.isOf(Blocks.SOUL_CAMPFIRE) || floorState.isOf(Blocks.CACTUS)
                || floorState.isOf(Blocks.SWEET_BERRY_BUSH) || floorState.isOf(Blocks.WITHER_ROSE)
                || floorState.isOf(Blocks.POWDER_SNOW)) return false;

        // Water is a valid rescue-navigation medium. Allow a swim node when the
        // player has clear body space; do not require a solid floor below it.
        if (feetState.isLiquid() || headState.isLiquid()) {
            return feetState.getCollisionShape(world, feet).isEmpty()
                    && headState.getCollisionShape(world, feet.up()).isEmpty();
        }
        return isPathClearance(world, feet, feetState)
                && isPathClearance(world, feet.up(), headState)
                && !floorState.getCollisionShape(world, feet.down()).isEmpty();
    }

    private static boolean isClosedOpenableDoor(BlockState state) {
        return state != null && state.getBlock() instanceof DoorBlock
                && state.contains(DoorBlock.OPEN) && !state.get(DoorBlock.OPEN);
    }

    private static boolean isPathClearance(World world, BlockPos pos, BlockState state) {
        // Closed doors are not solid route blockers: they are explicit interaction nodes.
        return state.getCollisionShape(world, pos).isEmpty()
                || (state.getBlock() instanceof DoorBlock && state.contains(DoorBlock.OPEN));
    }

    private static boolean isDoorOpenAt(World world, BlockPos pos) {
        for (BlockPos check : new BlockPos[]{pos, pos.up(), pos.down()}) {
            BlockState state = world.getBlockState(check);
            if (state.getBlock() instanceof DoorBlock && state.contains(DoorBlock.OPEN)
                    && state.get(DoorBlock.OPEN)) return true;
        }
        return false;
    }

    private static void abandonBlockedDoor(RescueNavigation nav, BlockPos pos) {
        nav.blockedDoors.add(pos.toImmutable());
        nav.path = List.of();
        nav.pathIndex = 0;
        nav.doorWaitTicks = 0;
        nav.doorAttempts = 0;
        nav.waitingDoor = null;
    }

    private static boolean openDoorOnPath(MinecraftClient mc, RescueNavigation nav, BlockPos waypoint) {
        ClientPlayerEntity player = mc.player;
        if (player == null || mc.world == null || mc.interactionManager == null) return false;

        // Once interacted with, do not move or jump until the client receives the
        // authoritative block update confirming that this exact door is open.
        if (nav.waitingDoor != null) {
            BlockPos pending = nav.waitingDoor;
            if (isDoorOpenAt(mc.world, pending)) {
                nav.waitingDoor = null;
                nav.doorWaitTicks = 0;
                nav.doorAttempts = 0;
                nav.lastDoorAttempt = null;
                releaseReturnKeys(mc);
                return true; // one settling tick; resume pathing on the next tick
            }
            releaseReturnKeys(mc);
            nav.doorWaitTicks++;
            if (nav.doorWaitTicks < 10) return true;
            if (nav.doorAttempts >= 3) {
                abandonBlockedDoor(nav, pending);
                return true;
            }
            nav.waitingDoor = null; // retry interaction below
        }

        BlockPos[] candidates = {waypoint, waypoint.up(), player.getBlockPos(), player.getBlockPos().up()};
        for (BlockPos pos : candidates) {
            BlockState state = mc.world.getBlockState(pos);
            if (!isClosedOpenableDoor(state)) continue;
            if (nav.blockedDoors.contains(pos)) continue;

            aimAt(player, Vec3d.ofCenter(pos));
            HitResult hit = player.raycast((float) player.getBlockInteractionRange(), 1.0f, false);
            if (!(hit instanceof BlockHitResult blockHit)) {
                releaseReturnKeys(mc);
                if (++nav.doorWaitTicks >= 12) abandonBlockedDoor(nav, pos);
                return true;
            }
            BlockState hitState = mc.world.getBlockState(blockHit.getBlockPos());
            // A door has two block halves; accept a ray hit on either half of the same door.
            if (!(hitState.getBlock() instanceof DoorBlock) || hitState.getBlock() != state.getBlock()
                    || !isClosedOpenableDoor(hitState)) {
                releaseReturnKeys(mc);
                if (++nav.doorWaitTicks >= 12) abandonBlockedDoor(nav, pos);
                return true;
            }

            var result = mc.interactionManager.interactBlock(player, Hand.MAIN_HAND, blockHit);
            releaseReturnKeys(mc);
            if (result.isAccepted()) {
                nav.waitingDoor = pos.toImmutable();
                nav.lastDoorAttempt = pos.toImmutable();
                nav.lastDoorAttemptAt = System.currentTimeMillis();
                nav.doorAttempts++;
                nav.doorWaitTicks = 0;
                return true;
            }
            if (++nav.doorWaitTicks >= 8) abandonBlockedDoor(nav, pos);
            return true;
        }
        nav.doorWaitTicks = 0;
        return false;
    }

    private static Vec3d stasisAimPoint(World world, BlockPos target) {
        var outline = world.getBlockState(target).getOutlineShape(world, target, ShapeContext.absent());
        if (outline.isEmpty()) return Vec3d.ofCenter(target);
        return outline.getBoundingBox().offset(target).getCenter();
    }

    private static boolean canSeePlayerFrom(World world, ClientPlayerEntity player, BlockPos stand, PlayerEntity target) {
        if (world == null || player == null || target == null) return false;
        Vec3d from = stand.equals(player.getBlockPos()) ? player.getEyePos()
                : new Vec3d(stand.getX() + 0.5, stand.getY() + 1.62, stand.getZ() + 0.5);
        HitResult hit = world.raycast(new RaycastContext(from, target.getEyePos(),
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player));
        return !(hit instanceof BlockHitResult);
    }

    private static boolean canSeeTargetFrom(World world, ClientPlayerEntity player, BlockPos stand, BlockPos target) {
        Vec3d from = new Vec3d(stand.getX() + 0.5, stand.getY() + 1.62, stand.getZ() + 0.5);
        HitResult hit = world.raycast(new RaycastContext(from, stasisAimPoint(world, target),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
        return hit instanceof BlockHitResult blockHit && blockHit.getBlockPos().equals(target);
    }

    private static List<BlockPos> findRescuePath(World world, ClientPlayerEntity player, BlockPos start, List<BlockPos> goals) {
        return findRescuePath(world, player, start, goals, Set.of());
    }

    private static List<BlockPos> findRescuePath(World world, ClientPlayerEntity player, BlockPos start,
                                                  List<BlockPos> goals, Set<BlockPos> blockedDoors) {
        if (goals.isEmpty()) return List.of();
        Set<BlockPos> goalSet = new HashSet<>(goals);
        PriorityQueue<PathNode> open = new PriorityQueue<>(Comparator.comparingDouble((PathNode node) -> node.cost + pathHeuristic(node.pos, goals)));
        Map<BlockPos, Integer> costs = new HashMap<>();
        Map<BlockPos, BlockPos> parents = new HashMap<>();
        costs.put(start, 0);
        open.add(new PathNode(start, 0));
        BlockPos found = null;
        int expanded = 0;
        while (!open.isEmpty() && expanded++ < 3000) {
            PathNode node = open.poll();
            if (node.cost != costs.getOrDefault(node.pos, Integer.MAX_VALUE)) continue;
            if (goalSet.contains(node.pos)) { found = node.pos; break; }
            for (Direction direction : List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST)) {
                BlockPos base = node.pos.offset(direction);
                for (int dy : new int[]{0, 1, -1}) {
                    BlockPos next = base.add(0, dy, 0);
                    if (Math.abs(next.getX() - start.getX()) > 24 || Math.abs(next.getZ() - start.getZ()) > 24
                            || Math.abs(next.getY() - start.getY()) > 6
                            || blockedDoors.contains(next) || blockedDoors.contains(next.up())
                            || !canStandAt(world, next)) continue;
                    int nextCost = node.cost + (dy == 0 ? 10 : dy > 0 ? 18 : 12);
                    BlockState feet = world.getBlockState(next);
                    BlockState head = world.getBlockState(next.up());
                    if (isClosedOpenableDoor(feet) || isClosedOpenableDoor(head)) nextCost += 12;
                    if (nextCost >= costs.getOrDefault(next, Integer.MAX_VALUE)) continue;
                    costs.put(next, nextCost);
                    parents.put(next, node.pos);
                    open.add(new PathNode(next, nextCost));
                }
            }
        }
        if (found == null) return List.of();
        List<BlockPos> path = new ArrayList<>();
        BlockPos current = found;
        path.add(current);
        while (!current.equals(start)) {
            current = parents.get(current);
            if (current == null) return List.of();
            path.add(current);
        }
        Collections.reverse(path);
        return path;
    }

    private static int pathHeuristic(BlockPos pos, List<BlockPos> goals) {
        int best = Integer.MAX_VALUE;
        for (BlockPos goal : goals) {
            int distance = Math.abs(pos.getX() - goal.getX()) + Math.abs(pos.getY() - goal.getY()) + Math.abs(pos.getZ() - goal.getZ());
            best = Math.min(best, distance * 10);
        }
        return best;
    }

    private static boolean tryBreakRescueObstruction(MinecraftClient mc, BlockPos target, float reach) {
        ClientPlayerEntity player = mc.player;
        if (player == null || mc.world == null || mc.interactionManager == null) return false;
        if (rescueBreakingBlock != null && mc.world.getBlockState(rescueBreakingBlock).isAir()) {
            mc.interactionManager.cancelBlockBreaking();
            rescueBreakingBlock = null;
            return true;
        }
        HitResult hit = player.raycast(reach, 1.0f, false);
        if (!(hit instanceof BlockHitResult blockHit) || blockHit.getBlockPos().equals(target)) {
            if (rescueBreakingBlock != null) { mc.interactionManager.cancelBlockBreaking(); rescueBreakingBlock = null; }
            return false;
        }
        BlockPos pos = blockHit.getBlockPos();
        BlockState state = mc.world.getBlockState(pos);
        float hardness = state.getHardness(mc.world, pos);
        if (pos.getY() < player.getBlockPos().getY() || state.isAir() || hardness < 0.0f || hardness > 2.5f
                || mc.world.getBlockEntity(pos) != null) {
            if (rescueBreakingBlock != null) { mc.interactionManager.cancelBlockBreaking(); rescueBreakingBlock = null; }
            return false;
        }
        if (rescueBreakingBlock == null || !rescueBreakingBlock.equals(pos)) {
            mc.interactionManager.cancelBlockBreaking();
            rescueBreakingBlock = pos.toImmutable();
            if (!mc.interactionManager.attackBlock(pos, blockHit.getSide())) {
                rescueBreakingBlock = null;
                return false;
            }
        } else {
            mc.interactionManager.updateBlockBreakingProgress(pos, blockHit.getSide());
        }
        mc.options.forwardKey.setPressed(false);
        mc.options.jumpKey.setPressed(false);
        return true;
    }

    private static final class RescueNavigation {
        final RescueRequest request;
        final Vec3d origin;
        final BlockPos originBlock;
        final RegistryKey<World> dimension;
        final float savedYaw, savedPitch;
        List<BlockPos> goals;
        boolean stayAtAccess;
        final long startedAt = System.currentTimeMillis();
        List<BlockPos> path;
        int pathIndex;
        boolean returning;
        int accessWaitTicks;
        BlockPos activeAccessGoal;
        final Set<BlockPos> rejectedAccessGoals = new HashSet<>();
        boolean accessRejectionReported;
        boolean waitingForAimSync;
        boolean waitingForHealing;
        int aimSyncTicks;
        int doorWaitTicks;
        int doorAttempts;
        BlockPos waitingDoor;
        final Set<BlockPos> blockedDoors = new HashSet<>();
        BlockPos lastDoorAttempt;
        long lastDoorAttemptAt;
        Vec3d lastProgressPosition;
        int stuckTicks;
        int stuckReplans;
        int pathRetryAttempts;
        long nextPathRetryAt;
        long invalidTargetSince;
        RescueNavigation(RescueRequest request, Vec3d origin, BlockPos originBlock, RegistryKey<World> dimension,
                         float savedYaw, float savedPitch, List<BlockPos> goals, List<BlockPos> path, boolean stayAtAccess) {
            this.request = request; this.origin = origin; this.originBlock = originBlock; this.dimension = dimension;
            this.savedYaw = savedYaw; this.savedPitch = savedPitch; this.goals = new ArrayList<>(goals);
            this.path = path; this.pathIndex = path.size() > 1 ? 1 : 0; this.stayAtAccess = stayAtAccess;
            this.lastProgressPosition = origin;
        }
    }

    private record PathNode(BlockPos pos, int cost) { }

    private static byte[] derive(char[] password, byte[] salt) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(password, salt, 120_000, 256);
        try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
        finally { spec.clearPassword(); Arrays.fill(password, '\0'); }
    }
    private static byte[] hmac(byte[] key, byte[] data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256"); mac.init(new SecretKeySpec(key, "HmacSHA256")); return mac.doFinal(data);
    }
    private static void feedback(Text message) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null) mc.execute(() -> { if (mc.player != null) mc.player.sendMessage(Text.literal(TAG).append(message), false); });
    }

    private static void feedback(String message, String color) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc != null) mc.execute(() -> { if (mc.player != null) mc.player.sendMessage(Text.literal(TAG + message).styled(s -> s.withColor(switch (color) {
            case "green" -> 0x55FF55; case "red" -> 0xFF5555; case "aqua" -> 0x55FFFF; case "gold" -> 0xFFAA00;
            case "light_purple" -> 0xFF55FF; case "yellow" -> 0xFFFF55; default -> 0xAAAAAA;
        })), false); });
    }
    private static final class PearlObserverQuery {
        final String queryId, peerName, scopeHash, serverHash, dimension, sourceStatus, candidateId;
        final BlockPos stasis;
        final Vec3d candidate;
        final long startedAt;
        final Set<String> expectedRooms;
        volatile String chosenRoom;
        PearlObserverQuery(String queryId, String peerName, String scopeHash, String serverHash, String dimension,
                           String sourceStatus, BlockPos stasis, Vec3d candidate, String candidateId,
                           long startedAt, Set<String> expectedRooms) {
            this.queryId = queryId; this.peerName = peerName; this.scopeHash = scopeHash; this.serverHash = serverHash;
            this.dimension = dimension; this.sourceStatus = sourceStatus; this.stasis = stasis.toImmutable();
            this.candidate = candidate; this.candidateId = candidateId;
            this.startedAt = startedAt; this.expectedRooms = Set.copyOf(expectedRooms);
        }
    }

    private static final class CooldownQuorum {
        final String queryId, scopeHash, serverHash;
        final long startedAt;
        final Set<String> expectedRooms;
        final Map<String, Long> reports = new ConcurrentHashMap<>();
        CooldownQuorum(String queryId, String scopeHash, String serverHash, long startedAt, Set<String> expectedRooms) {
            this.queryId = queryId; this.scopeHash = scopeHash; this.serverHash = serverHash;
            this.startedAt = startedAt; this.expectedRooms = Set.copyOf(expectedRooms);
        }
    }

    private record AutoBotSkill(String id,String name,long createdAt,List<HubAction> actions) { }
    private record AutoBotCatalogEntry(String id,String name) { }
    private record AutoBotItemCondition(String type, String value) { }
    private record AutoBotItemTrigger(String itemId, String skillId, List<AutoBotItemCondition> conditions) { }
    private record HubAction(int durationTicks,float yaw,float pitch,int selectedSlot,String heldItemId,
                             boolean forward,boolean back,boolean left,boolean right,boolean jump,boolean sneak,
                             boolean sprint,boolean use,boolean attack,String menuTitle,int menuSlot,String menuItemId,
                             String menuItemName,int menuButton,int blockX,int blockY,int blockZ,String blockSide,
                             double hitX,double hitY,double hitZ,String blockDimension,int blockHand) {
        HubAction(int durationTicks,float yaw,float pitch,int selectedSlot,String heldItemId,
                  boolean forward,boolean back,boolean left,boolean right,boolean jump,boolean sneak,
                  boolean sprint,boolean use,boolean attack,String menuTitle,int menuSlot,String menuItemId,
                  String menuItemName,int menuButton) {
            this(durationTicks,yaw,pitch,selectedSlot,heldItemId,forward,back,left,right,jump,sneak,sprint,use,attack,
                    menuTitle,menuSlot,menuItemId,menuItemName,menuButton,0,0,0,"",0,0,0,"",-1);
        }
        static HubAction blockInteraction(float yaw,float pitch,int slot,String heldItem,BlockPos pos,Direction side,
                                          Vec3d hit,String dimension,int hand) {
            return new HubAction(0,yaw,pitch,slot,heldItem,false,false,false,false,false,false,false,false,false,
                    "",-5,"","",0,pos.getX(),pos.getY(),pos.getZ(),side.name(),hit.x,hit.y,hit.z,dimension,hand);
        }
        HubAction withDuration(int d){return new HubAction(d,yaw,pitch,selectedSlot,heldItemId,forward,back,left,right,jump,sneak,sprint,use,attack,menuTitle,menuSlot,menuItemId,menuItemName,menuButton,blockX,blockY,blockZ,blockSide,hitX,hitY,hitZ,blockDimension,blockHand);}
        boolean sameInput(HubAction o){return o!=null&&menuSlot==-1&&o.menuSlot==-1&&Float.compare(yaw,o.yaw)==0&&Float.compare(pitch,o.pitch)==0
                &&selectedSlot==o.selectedSlot&&Objects.equals(heldItemId,o.heldItemId)&&forward==o.forward&&back==o.back&&left==o.left
                &&right==o.right&&jump==o.jump&&sneak==o.sneak&&sprint==o.sprint&&use==o.use&&attack==o.attack;}
    }

    private static final class DoctorPreparation {
        final String serverHash;
        final List<String> targets = new ArrayList<>();
        int targetIndex, candidateIndex, potionsBeforeGive;
        String targetMode, lastCommand, modeBeforeCommand;
        List<String> candidates = List.of();
        long nextAttemptAt, refillStartedAt;
        boolean refillStarted;
        DoctorPreparation(String serverHash) { this.serverHash = serverHash; }
    }

    private static final class HealingTask {
        final String targetName;
        UUID targetUuid;
        final long startedAt = System.currentTimeMillis();
        final int originalSlot;
        int swappedHotbarSlot = -1, lastSwappedInventorySlot = -1;
        ItemStack displacedHotbarStack = ItemStack.EMPTY;
        final float originalYaw, originalPitch;
        final boolean originalCreativeMode;
        final boolean restoreToCreative;
        final String originalGameModeCommand;
        long nextActionAt, creativePhaseStartedAt, modeSwitchNextAt;
        int creativePhase, potionCountBeforeGive, creativeRestoreAttempts;
        boolean initialSurvivalModeChecked, creativeRefillPending, allowPostHealingRefill, postHealingRefillInProgress;
        String creativePhaseAfterRefillMode = "survival", postHealingFinishMessage;
        String modeSwitchTarget, modeSwitchLastCommand;
        int modeSwitchCandidateIndex, aimSyncTicks;
        UUID aimSyncTargetUuid;
        final List<String> modeSwitchCandidates = new ArrayList<>();
        RescueNavigation approachNavigation;
        Vec3d approachTargetPosition;
        int approachReplans;
        final Set<BlockPos> approachBlockedDoors = new HashSet<>();
        boolean approachAnnounced;
        long approachStartedAt, nextApproachRetryAt, targetUnavailableSince, lastTargetLookupAt;
        long lastThrowFeedbackAt;
        int creativeCompletionId = -1, creativeSuggestionStage, creativeCandidateIndex;
        long creativeSuggestionsStartedAt;
        final List<String> creativeCommandCandidates = new ArrayList<>();
        String creativeCommandUsed;
        String stopAfterScreenCloseMessage;
        boolean survivalModeSwitchAttempted;
        boolean creativeSuggestionsPending, creativeProbeAttempted, creativeCommandAttempted, creativeHintPublished;

        int throwsUsed;
        float lastKnownMaxHealth = -1.0f, lastObservedTargetHealth = -1.0f;
        long lastHealthProgressAt = startedAt, healthQueryStartedAt;
        boolean resumeHealingAfterRefill, threwPotion;
        HealingTask(String targetName, UUID targetUuid, ClientPlayerEntity player) {
            this.targetName = targetName;
            this.targetUuid = targetUuid;
            this.originalSlot = player.getInventory().getSelectedSlot();
            this.originalYaw = player.getYaw();
            this.originalPitch = player.getPitch();
            this.originalCreativeMode = player.isCreative();
            MinecraftClient mc = MinecraftClient.getInstance();
            this.restoreToCreative = postPullCreativeRefillEnabled || this.originalCreativeMode
                    || (creativeModePreviouslyObserved
                    && Objects.equals(creativeModeKnownServerHash, pearlServerFingerprint(mc)));
            this.originalGameModeCommand = currentGameModeCommand(player);
            this.initialSurvivalModeChecked = "survival".equals(currentGameModeCommand(player));
            this.nextActionAt = System.currentTimeMillis() + 700L;
        }
    }
    private record PlayerHistoryHitbox(int left, int top, int right, int bottom, String player) { }
    private record SquadStatusEntry(String name, float health, float maxHealth, int totems, String armor, String pearl, boolean online, long updatedAt) {
        SquadStatusEntry withOnline(boolean value) { return new SquadStatusEntry(name, health, maxHealth, totems, armor, pearl, value, updatedAt); }
    }
    private record RescueRequest(String owner, BlockPos pos, String trigger, Vec3d sourcePosition, String sourceDimension) {
        RescueRequest(String owner, BlockPos pos, String trigger) { this(owner, pos, trigger, null, "unknown"); }
        RescueRequest(String owner, BlockPos pos) { this(owner, pos, "Запрос от клиента", null, "unknown"); }
    }
    private record RescueHistoryEntry(long timestamp, String owner, String trigger, String hostPosition, String rescuedPosition, String targetPosition, String dimension, String outcome) {
        static RescueHistoryEntry parse(String row) {
            String[] parts = row.split("\\|", 8);
            if (parts.length == 6) return new RescueHistoryEntry(Long.parseLong(parts[0]), parts[1], "Причина не записана", parts[2], "unknown", parts[3], parts[4], parts[5]);
            if (parts.length == 7) return new RescueHistoryEntry(Long.parseLong(parts[0]), parts[1], parts[2].startsWith("trigger=") ? parts[2].substring(8) : parts[2], parts[3], "unknown", parts[4], parts[5], parts[6]);
            if (parts.length != 8) throw new IllegalArgumentException("Invalid history row");
            return new RescueHistoryEntry(Long.parseLong(parts[0]), parts[1], parts[2].startsWith("trigger=") ? parts[2].substring(8) : parts[2], parts[3], parts[4].startsWith("rescued=") ? parts[4].substring(8) : parts[4], parts[5].startsWith("stasis=") ? parts[5].substring(7) : parts[5], parts[6], parts[7]);
        }
    }
    private record PendingBlockBreak(String playerName, boolean teammate, long observedAt, boolean ambiguous) { }
    private record RestoreView(float yaw, float pitch) { }
    private static final class ClientPeer {
        final String id; final String name; final LineConnection connection; volatile BlockPos stasis;
        volatile float health = -1.0f, maxHealth = -1.0f;
        volatile int totems;
        volatile String armorStatus = "UNKNOWN";
        volatile long lastTelemetryAt;
        volatile String pearlStatus = "UNKNOWN", pearlDimension = "unknown", pearlServerHash = "";
        volatile String remotePearlStatus = "UNKNOWN";
        volatile long lastRemotePearlAt;
        volatile Vec3d pearlPos;
        volatile long lastPearlAt, lastPearlReminderAt;
        volatile boolean pearlTrajectoryExpected;
        volatile String pearlTrajectoryStatus = "UNKNOWN", pearlTrajectoryDimension = "unknown", pearlTrajectoryServerHash = "";
        volatile Vec3d pearlTrajectoryPos;
        volatile int pearlTrajectoryFlags, pearlTrajectoryBounceCount;
        volatile long pearlTrajectoryStableMillis, lastPearlTrajectoryAt;
        volatile double pearlTrajectoryVelocityY;
        volatile String pearlTrajectoryCandidateId = "-";
        volatile long pingMillis = -1L, lastPingAt;
        volatile long lastHealthQueryAt, lastDoctorHealthAt;
        volatile float doctorHealth = -1.0f, doctorMaxHealth = -1.0f;
        volatile boolean shareTelemetry = true;
        final Set<String> autoBotSubscriptions = ConcurrentHashMap.newKeySet();
        ClientPeer(String id, String name, LineConnection connection) { this.id = id; this.name = name; this.connection = connection; }
    }
}