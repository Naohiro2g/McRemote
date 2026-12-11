package club.code2create.mcremote;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.command.PluginCommand;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.NullMarked;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;

public class McRemote extends JavaPlugin implements Listener {
    static final boolean DEFAULT_AUTH_ENFORCEMENT = true;

    private static final Logger logger = Logger.getLogger("McRemote");
    private final RightClickDeduplicator rightClickDeduplicator = new RightClickDeduplicator();

    private ServerListenerThread serverThread;
    // 追加はリスナースレッド、反復（TickHandler / イベント handler）は主スレッドで並行。
    // snapshot 反復で ConcurrentModificationException を起こさない CopyOnWriteArrayList を使う。
    private final List<RemoteSession> sessions = new CopyOnWriteArrayList<>();
    private static boolean luckPermsEnabled = false;
    public static McRemote instance;
    private IPermissionManager permissionManager;
    private int defaultBuildRange;
    private java.util.List<String> supportedMinecraftVersions;
    // 認証（wire §6.5）：pairing/token の正本は plugin 常駐。複数 session スレッド＋/mcremote pair の
    // 主スレッドから共有アクセスされるため concurrent 実装（169e64f の CME 教訓）。
    private TokenStore tokenStore;
    private CredentialService credentialService;
    private PairingManager pairingManager;
    private boolean authEnforcement;
    private int maxSessionsPerUuid;
    // b3 resource catalog は registry が確立した plugin enable 時に一度だけ生成し、全 session で共有する。
    private CatalogService catalogService;
    private RuntimePolicy runtimePolicy;
    private WorkAdmission workAdmission;
    private LightningRuntimePolicy lightningRuntimePolicy;
    private LightningRateAdmission lightningRateAdmission;
    private SoundRateAdmission soundRateAdmission;
    private PreAuthPolicy preAuthPolicy;
    private PreAuthAdmission preAuthAdmission;
    private ConnectionLimitStats connectionLimitStats;
    private DiagnosticLog diagnosticLog;
    private long nextConnectionLimitLog;
    private CoordinateHud coordinateHud;

    PreAuthPolicy preAuthPolicy() { return preAuthPolicy; }
    PreAuthAdmission preAuthAdmission() { return preAuthAdmission; }
    DiagnosticLog diagnosticLog() { return diagnosticLog; }

    @Override
    public void onEnable(){
        instance = this;
        this.saveDefaultConfig();
        FileConfiguration config = this.getConfig();
        List<String> legacyErrors = LegacyConfigKeys.errors(config);
        if (!legacyErrors.isEmpty()) {
            logger.severe("Unsupported legacy keys in plugins/McRemote/config.yml. Stopping the entire Paper server.");
            legacyErrors.forEach(logger::severe);
            logger.severe("Keep the intended values under the new keys, remove the b5: and b7: sections, "
                    + "then restart Paper. No config values have been migrated or saved.");
            getServer().shutdown();
            return;
        }
        boolean hudEnabled = config.getBoolean("hud.enabled", true);
        // Validate mappings before default insertion can create their child sections.
        HudColors hudColors = hudEnabled ? HudColors.load(config, logger::warning) : HudColors.DEFAULT;
        migrateMissingConfigDefaults(config);
        removeDeprecatedCredentialConfig(config);
        removeDeprecatedLightningPermissionConfig(config);

        // 認証ストアを serverThread 起動前に用意する（接続到来時の RemoteSession ctor が参照するため）。
        // リリース既定は enforced。false は token 無し hello を許可する明示的な開発 override のみ。
        this.authEnforcement = config.getBoolean(
                "auth.enforcement", DEFAULT_AUTH_ENFORCEMENT);
        logger.info("Auth enforcement: " + this.authEnforcement);
        long pairCodeTtl = config.getLong("auth.pair_code_ttl_seconds", 120);
        long sessionTokenTtl = config.getLong("auth.session_token_ttl_seconds", 7200);
        this.maxSessionsPerUuid = Math.max(1, config.getInt("auth.max_sessions_per_uuid", 16));
        logger.info("Max sessions per UUID: " + this.maxSessionsPerUuid);
        int maxLongLivedCredentials = Math.max(1,
                config.getInt("auth.max_long_lived_credentials_per_uuid", 16));
        Path snapshotPath = resolveCredentialPath(config.getString(
                "auth.credential_store_path", "credential-store/snapshot.json"));
        Path authorityPath = resolveCredentialPath(config.getString(
                "auth.revocation_authority_path", "credential-revocations"));
        this.credentialService = new CredentialService(
                snapshotPath, authorityPath, maxLongLivedCredentials);
        logger.info("Credential domain health: " + credentialService.health()
                + " (" + credentialService.healthDetail() + ")");
        this.tokenStore = new TokenStore(credentialService);
        int maxPlayers = getServer().getMaxPlayers();
        this.preAuthPolicy = PreAuthPolicy.forMaxPlayers(maxPlayers, pairCodeTtl);
        this.connectionLimitStats = new ConnectionLimitStats();
        this.diagnosticLog = new DiagnosticLog(logger, System::nanoTime);
        this.preAuthAdmission = new PreAuthAdmission(preAuthPolicy, connectionLimitStats);
        this.nextConnectionLimitLog = System.nanoTime() + 30_000_000_000L;
        logger.info("Connection profile: max-players=" + maxPlayers
                + " profile=" + PreAuthPolicy.profilePlayers(maxPlayers) + " " + preAuthPolicy);
        if (maxPlayers > 32) {
            logger.warning("max-players exceeds the current 32-player connection profile; "
                    + "using its bounded limits without claiming capacity above 32 players.");
        }
        this.pairingManager = new PairingManager(tokenStore, pairCodeTtl, sessionTokenTtl,
                preAuthPolicy.maxPendingPairs(), connectionLimitStats);
        this.catalogService = new CatalogService();
        this.runtimePolicy = RuntimePolicy.from(config);
        this.workAdmission = new WorkAdmission(runtimePolicy);
        this.lightningRuntimePolicy = LightningRuntimePolicy.from(config);
        this.lightningRateAdmission = new LightningRateAdmission(lightningRuntimePolicy);
        this.soundRateAdmission = new SoundRateAdmission(SoundRateAdmission.Policy.from(config));
        logger.info("Connection command queue capacity: "
                + runtimePolicy.connectionQueueCapacity());
        logger.info("Resource catalog ready: blocks=" + catalogService.getBlockCount()
                + " entities=" + catalogService.getEntityCount()
                + " particles=" + catalogService.getParticleCount()
                + " bytes=" + catalogService.getSerializedBytes()
                + " hash=" + catalogService.getCatalogHash());
        PluginCommand mcremoteCommand = getCommand("mcremote");
        coordinateHud = hudEnabled
                ? new CoordinateHud(this::sessionsFor, config.getBoolean("hud.toggle_on_swap", CoordinateHud.DEFAULT_TOGGLE_ON_SWAP),
                        hudColors) : null;
        if (mcremoteCommand != null) {
            PairCommand command = new PairCommand(
                    this, pairingManager, credentialService, coordinateHud, diagnosticLog);
            mcremoteCommand.setExecutor(command);
            mcremoteCommand.setTabCompleter(command);
        } else {
            logger.warning("Command 'mcremote' not registered in plugin.yml; /mcremote pair unavailable");
        }

        // config.yml から権限・meta 関連の設定を読み込む
        String onlinePermission = config.getString("luckperm_permissions.online", "mcr.online");
        String offlinePermission = config.getString("luckperm_permissions.offline", "mcr.offline");
        String buildRangeMetaKey = config.getString("luckperm_permissions.build.range", "mcr.build.range");
        String buildBlocksMetaKey = config.getString("luckperm_permissions.build.blocks", "mcr.build.blocks");
        int defaultBuildRange = config.getInt("default_build_range", 32);
        supportedMinecraftVersions = MinecraftTargets.bundled();
        if (MinecraftTargets.differsFromConfig(config, supportedMinecraftVersions)) {
            logger.warning("config supported_mc_versions differs from the bundled declaration; hello uses "
                    + supportedMinecraftVersions + ". The configured value is preserved.");
        }
        int defaultBuildBlocks = config.getInt("default_build_blocks", ConstructionPermissions.DEFAULT_BUILD_BLOCKS);
        this.defaultBuildRange = defaultBuildRange;

        // LuckPerms の有無をチェック　→　存在するなら LuckPermsPermissionManager を生成
        luckPermsEnabled = (Bukkit.getPluginManager().getPlugin("LuckPerms") != null);
        if (luckPermsEnabled) {
            logger.info("initializing PermissionManager (LuckPermsPermissionManager)");
            this.permissionManager = new LuckPermsPermissionManager(
                    this, onlinePermission, offlinePermission, buildRangeMetaKey, buildBlocksMetaKey);
        } else {
            logger.info("initializing FallbackPermissionManager");
            this.permissionManager = new FallbackPermissionManager(
                    onlinePermission, offlinePermission, defaultBuildRange, defaultBuildBlocks);
        }

        // 認証・認可の依存を全て初期化してから socket を公開する。
        int port = config.getInt("api_port");
        try {
            serverThread = new ServerListenerThread(this, new InetSocketAddress(port));
            new Thread(serverThread).start();
            logger.info("Server started at port " + port);
            SocketKeepAlive.logStartupStatus(logger);
        } catch (Exception e) {
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            logger.warning(sw.toString());
            logger.warning("Failed to start Server");
            return;
        }

        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().scheduleSyncRepeatingTask(this, new TickHandler(), 1, 1);
        getServer().getScheduler().runTaskTimerAsynchronously(
                this, credentialService::reconcileIfNeeded, 200L, 200L);
        if (coordinateHud != null) {
            getServer().getScheduler().runTaskTimer(this,
                    () -> coordinateHud.tick(getServer().getOnlinePlayers()), 1L, CoordinateHud.UPDATE_INTERVAL_TICKS);
        }
        saveResources();
    }

    private Path resolveCredentialPath(String configured) {
        Path value = Path.of(configured == null ? "" : configured.trim());
        return value.isAbsolute() ? value.normalize()
                : getDataFolder().toPath().resolve(value).toAbsolutePath().normalize();
    }

    /** Adds missing packaged defaults without overwriting operator values. */
    private void migrateMissingConfigDefaults(FileConfiguration config) {
        LegacyConfigKeys.Update migration = LegacyConfigKeys.addMissingDefaults(config, config.getDefaults());
        if (!migration.changed()) {
            return;
        }
        saveConfig();
        if (!migration.added().isEmpty()) {
            logger.info("Added missing config defaults: " + String.join(", ", migration.added()));
        }
        if (!migration.removed().isEmpty()) {
            logger.warning("Removed legacy config keys: " + String.join(", ", migration.removed()));
        }
    }

    private void removeDeprecatedCredentialConfig(FileConfiguration config) {
        if (config.contains("auth.player_token_ttl_seconds")) {
            config.set("auth.player_token_ttl_seconds", null);
            saveConfig();
            logger.info("Removed deprecated auth.player_token_ttl_seconds; "
                    + "long-lived credentials use expires_at=null until explicit revoke");
        }
    }

    private void removeDeprecatedLightningPermissionConfig(FileConfiguration config) {
        if (config.contains("luckperm_permissions.lightning")) {
            config.set("luckperm_permissions.lightning", null);
            saveConfig();
            logger.info("Removed deprecated lightning-specific permission configuration");
        }
    }

    private void saveResources(){
        File configFile = new File(getDataFolder(), "config.yml");
        if (!configFile.exists()){
            this.saveResource("config.yml", false);
        }
    }

    @Override
    public void onDisable(){
        if (coordinateHud != null) coordinateHud.close();
        if (credentialService != null) { credentialService.close(); }
        getServer().getScheduler().cancelTasks(this);
        for (RemoteSession session: sessions) {
            try {
                session.close();
            } catch (Exception e) {
                logger.warning("Failed to close RemoteSession");
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                logger.warning(sw.toString());
            }
        }
        if (serverThread != null) {
            serverThread.running = false;
            try {
                serverThread.serverSocket.close();
            } catch (Exception e) {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                logger.warning(sw.toString());
            }
            serverThread = null;
        }
        logConnectionLimitSummary();
    }

    private void logConnectionLimitSummary() {
        if (connectionLimitStats != null) {
            String summary = connectionLimitStats.drainSummary();
            if (summary != null) logger.info(summary);
        }
        if (diagnosticLog != null) {
            String diagSummary = diagnosticLog.drainSummary();
            if (diagSummary != null) logger.info(diagSummary);
        }
    }

    public int getDefaultBuildRange() {
        return this.defaultBuildRange;
    }

    public java.util.List<String> getSupportedMinecraftVersions() {
        return supportedMinecraftVersions;
    }

    public IPermissionManager getPermissionManager() {
        return this.permissionManager;
    }

    /** ペアリング state machine の正本（§6.5）。RemoteSession の pre-hello auth.* 経路が使う。 */
    public PairingManager getPairingManager() {
        return this.pairingManager;
    }

    /** 発行済み token ストア（hash のみ保存・§6.5）。hello 検証（次ステップ）が使う。 */
    public TokenStore getTokenStore() {
        return this.tokenStore;
    }

    public CredentialService getCredentialService() {
        return credentialService;
    }

    /** b3 resource catalog snapshot（plugin enable 時に生成、全 session 共通）。 */
    public CatalogService getCatalogService() {
        return this.catalogService;
    }

    RuntimePolicy getRuntimePolicy() {
        return runtimePolicy;
    }

    WorkAdmission getWorkAdmission() {
        return workAdmission;
    }

    LightningRuntimePolicy getLightningRuntimePolicy() {
        return lightningRuntimePolicy;
    }

    LightningRateAdmission getLightningRateAdmission() {
        return lightningRateAdmission;
    }

    SoundRateAdmission getSoundRateAdmission() {
        return soundRateAdmission;
    }

    /** enforcement トグル（§10.11.1 item5）。ON で hello が token 必須になる（次ステップで参照）。 */
    public boolean isAuthEnforcement() {
        return this.authEnforcement;
    }

    /** 同一 UUID の同時認証済み session 上限（versioning §10.11.1 item7）。 */
    public int getMaxSessionsPerUuid() {
        return this.maxSessionsPerUuid;
    }

    /** 現在 hello 済みで当該 UUID に束縛されている live session 数。 */
    public int countBoundSessions(UUID uuid) {
        int count = 0;
        for (RemoteSession session : sessions) {
            if (!session.pendingRemoval && session.isHelloComplete() && uuid.equals(session.getBoundUuid())) {
                count++;
            }
        }
        return count;
    }

    /** revoke/logout の線形化後、同じ credential で認証された全 session を終了対象へ mark。 */
    public void closeSessionsForCredential(UUID credentialId) {
        for (RemoteSession session : sessions) {
            if (credentialId.equals(session.getBoundCredentialId())) {
                session.requestCloseAfterFlush();
            }
        }
    }

    /** explicit reset は全 long-lived credential を失効させるため既存 session も閉じる。 */
    public void closeAllLongLivedSessions() {
        for (RemoteSession session : sessions) {
            if (session.getBoundTokenType() == TokenStore.TokenType.LONG_LIVED) {
                session.requestCloseAfterFlush();
            }
        }
    }

    @NullMarked
    private class TickHandler implements Runnable {
        private int firstSession;
        @Override
        public void run() {
            workAdmission.beginTick();
            lightningRateAdmission.beginTick();
            soundRateAdmission.beginTick();
            // CopyOnWriteArrayList の反復は snapshot。要素除去はリスト側 remove(Object) で行う
            // （snapshot iterator は remove() 非対応）。RemoteSession は equals 未override＝同一性判定。
            RemoteSession[] snapshot = sessions.toArray(RemoteSession[]::new);
            for (int i = 0; i < snapshot.length; i++) {
                RemoteSession s = snapshot[(firstSession + i) % snapshot.length];
                if (s.pendingRemoval) {
                    s.discardPendingBlockEdits();
                    s.close();
                    sessions.remove(s);
                } else {
                    s.tick();
                }
            }
            if (snapshot.length != 0) firstSession = (firstSession + 1) % snapshot.length;
            long now = System.nanoTime();
            if (now - nextConnectionLimitLog >= 0) {
                logConnectionLimitSummary();
                nextConnectionLimitLog = now + 30_000_000_000L;
            }
        }
    }

    /**
     * protocol 23 replaces b5's item-agnostic {@code block_right_click} with {@code pickaxe_poke}
     * (DECISIONS 2026-08-26-06): a finite event ring should not be spent on ordinary play (chests,
     * doors, crafting tables), so capture is gated on holding a {@link Tag#ITEMS_PICKAXES} item.
     * This is purely observational — {@code ignoreCancelled=true} and no result/use-item mutation
     * here — so the target block's own vanilla interaction (opening a chest, a door, etc.) still
     * happens unimpeded.
     *
     * Vanilla only swings the player's arm on right-click when the interaction itself has an
     * effect (opens a GUI, places a block, etc.) — poking a plain block with a pickaxe has none,
     * so a captured poke would otherwise give the player no visible confirmation it registered.
     * We swing explicitly once a poke is actually captured, so this never fires for unpaired
     * players or players without an active session — it is feedback for McRemote users only, not
     * a general animation change for every pickaxe right-click on the server.
     */
    @EventHandler(ignoreCancelled=true)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) {
            return;
        }
        ItemStack item = event.getItem();
        if (item == null || !Tag.ITEMS_PICKAXES.isTagged(item.getType())) {
            return;
        }
        Block clicked = event.getClickedBlock();
        EquipmentSlot hand = event.getHand();
        if (!rightClickDeduplicator.accept(
                event.getPlayer().getUniqueId(),
                DimensionResolver.canonical(clicked.getWorld()),
                clicked.getX(), clicked.getY(), clicked.getZ(),
                Bukkit.getCurrentTick(), hand)) {
            return;
        }
        List<RemoteSession> sessions = sessionsFor(event.getPlayer());
        if (sessions.isEmpty()) {
            return;
        }
        event.getPlayer().swingHand(hand);
        for (RemoteSession session : sessions) {
            Location origin = capturedOrigin(session);
            session.queueCapturedEvent(B5EventDto.pickaxePoke(
                    DimensionResolver.canonical(clicked.getWorld()),
                    blockPosition(origin),
                    List.of(
                            clicked.getX() - origin.getBlockX(),
                            clicked.getY() - origin.getBlockY(),
                            clicked.getZ() - origin.getBlockZ()),
                    event.getBlockFace().name().toLowerCase(Locale.ROOT),
                    BlockCodec.encode(clicked.getBlockData()),
                    hand == EquipmentSlot.OFF_HAND ? "off" : "main",
                    item.getType().getKey().toString()));
        }
    }

    @EventHandler
    public void onChatPosted(AsyncChatEvent event) {
        String message = PlainTextComponentSerializer.plainText().serialize(event.originalMessage());
        for (RemoteSession session : sessionsFor(event.getPlayer())) {
            Location origin = capturedOrigin(session);
            session.queueCapturedEvent(B5EventDto.chatPosted(
                    DimensionResolver.canonical(event.getPlayer().getWorld()), blockPosition(origin), message));
        }
    }

    @EventHandler
    public void onProjectileHit(ProjectileHitEvent event) {
        Projectile projectile = event.getEntity();
        if (!(projectile.getShooter() instanceof Player shooter)) {
            return;
        }
        for (RemoteSession session : sessionsFor(shooter)) {
            captureProjectileHit(session, event);
        }
    }

    private void captureProjectileHit(RemoteSession session, ProjectileHitEvent event) {
        Projectile projectile = event.getEntity();
        Location origin = capturedOrigin(session);
        Location hit = projectile.getLocation();
        Map<String, Object> target = new LinkedHashMap<>();
        if (event.getHitBlock() != null) {
            Block block = event.getHitBlock();
            target.put("kind", "block");
            target.put("block", BlockCodec.encode(block.getBlockData()));
            target.put("pos", List.of(
                    block.getX() - origin.getBlockX(),
                    block.getY() - origin.getBlockY(),
                    block.getZ() - origin.getBlockZ()));
            if (event.getHitBlockFace() != null) {
                target.put("face", event.getHitBlockFace().name().toLowerCase(Locale.ROOT));
            }
        } else if (event.getHitEntity() instanceof Player) {
            target.put("kind", "player");
        } else if (event.getHitEntity() != null) {
            target.put("kind", "entity");
            try {
                target.put("handle", session.issueEntityHandle(event.getHitEntity()));
            } catch (EntityHandleRegistry.CapacityException e) {
                session.recordEventCapacityDrop();
                return;
            }
        } else {
            return;
        }

        session.queueCapturedEvent(B5EventDto.projectileHit(
                DimensionResolver.canonical(hit.getWorld()),
                blockPosition(origin),
                List.of(
                        WireNumbers.position(hit.getX() - origin.getX()),
                        WireNumbers.position(hit.getY() - origin.getY()),
                        WireNumbers.position(hit.getZ() - origin.getZ())),
                projectile.getType().getKey().toString(),
                target));
    }

    private List<RemoteSession> sessionsFor(Player player) {
        UUID uuid = player.getUniqueId();
        List<RemoteSession> matching = new ArrayList<>();
        for (RemoteSession session : sessions) {
            if (!session.pendingRemoval && session.isHelloComplete() && uuid.equals(session.getBoundUuid())) {
                matching.add(session);
            }
        }
        return matching;
    }

    private static Location capturedOrigin(RemoteSession session) {
        Location origin = session.getOrigin();
        if (origin == null || origin.getWorld() == null) {
            throw new IllegalStateException("authenticated session has no build origin");
        }
        return origin.clone();
    }

    private static List<Integer> blockPosition(Location location) {
        return List.of(location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event){
        if (coordinateHud != null) coordinateHud.playerQuit(event.getPlayer());
        for (RemoteSession session: sessions) {
            session.handlePlayerQuitEvent(event.getPlayer().getUniqueId());
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event){
        for (RemoteSession session: sessions) {
            session.handlePlayerJoinEvent(event.getPlayer().getUniqueId());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHudSwapHand(PlayerSwapHandItemsEvent event) {
        if (coordinateHud != null && coordinateHud.isVisible(event.getPlayer())
                && coordinateHud.isToggleOnSwapEnabled(event.getPlayer())) {
            event.setCancelled(true);
            coordinateHud.togglePoint(event.getPlayer());
        }
    }

    /**
     * 接続された新規セッションを処理する
     */
    void handleConnection(RemoteSession newSession) {
        if (isIpBanned(newSession.getSocket())) {
            recordIpBanned(newSession.getSocket());
            newSession.close();
            return;
        }
        // CopyOnWriteArrayList.add は原子的なので外部同期は不要。
        sessions.add(newSession);
    }

    boolean isIpBanned(Socket socket) {
        if (socket == null || socket.getInetAddress() == null || getServer() == null) {
            return false;
        }
        Set<String> ipBans = getServer().getIPBans();
        return ipBans != null && ipBans.contains(socket.getInetAddress().getHostAddress());
    }

    void recordIpBanned(Socket socket) {
        if (diagnosticLog != null) {
            diagnosticLog.recordIpBanned(socket);
        }
    }

    public static McRemote getInstance() {
        return instance;
    }

    /**
     * 静的に LuckPerms の有無を返す
     */
    public static boolean isLuckPermsEnabled() {
        return luckPermsEnabled;
    }
}
