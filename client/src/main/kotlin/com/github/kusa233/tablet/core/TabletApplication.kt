package com.github.kusa233.tablet.core

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.math.Rectangle
import com.github.kusa233.tablet.bridge.PhysiologyBridge
import com.github.kusa233.tablet.net.PatientCodec
import com.github.kusa233.tablet.net.SimulationClient
import com.github.kusa233.tablet.persistence.BloodResultStore
import com.github.kusa233.tablet.persistence.LevelData
import com.github.kusa233.tablet.persistence.LevelStore
import com.github.kusa233.tablet.persistence.SaveSlots
import com.github.kusa233.tablet.persistence.SettingsStore
import com.github.kusa233.tablet.persistence.SlotInfo
import com.github.kusa233.tablet.render2d.PixelFont2d
import com.github.kusa233.tablet.render2d.PixelFont5x7Batch
import com.github.kusa233.tablet.render2d.RoomScene
import com.github.kusa233.tablet.server.Patient
import com.github.kusa233.tablet.server.PatientManager
import com.github.kusa233.tablet.ui.DevWindow
import com.github.kusa233.tablet.ui.DevWindowListener
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Top-level application screens. */
enum class Screen { MENU, LOAD, SETTINGS, GAME }

/**
 * The in-game ESC pause overlay state (the simulation keeps running its
 * loop but the server tick loop is paused via the PAUSE command).
 */
enum class PauseAction { RESUME, QUIT_TO_MENU }

/**
 * Tablet — a poisoning resuscitation simulator.
 *
 * The application boots into a main menu (big "TABLET" wordmark on the left,
 * NEW GAME / LOAD SAVE / SETTINGS / EXIT GAME on the right). Saves are
 * numbered slots under saves/slot/<n>/ — each slot directory holds that
 * run's patients, blood results and level.json (with the slot's creation
 * time). Starting a new game takes the lowest free slot; the load menu
 * lists slots with their formatted creation times and supports deleting
 * them. Inside a run the player walks a Terraria-style 2D resuscitation
 * room; right-clicking a monitor or a patient opens the corresponding UI.
 */
class TabletApplication : ApplicationAdapter() {

    companion object {
        @Volatile
        private var instance: TabletApplication? = null

        @JvmStatic
        fun shutdown() {
            instance?.let { app ->
                if (app.gameStarted) {
                    runCatching { app.client.saveAll() }
                    runCatching { app.client.close() }
                    app.embedded?.stop()
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Screen state
    // ------------------------------------------------------------------

    private var screen = Screen.MENU
    private var menuIndex = 0
    private var loadIndex = 0        // includes the BACK entry (last)
    private var settingsIndex = 0
    private var armedDeleteSlot = -1  // slot awaiting delete confirmation

    private val slotRoot = Path.of("saves", "slot")
    private var slots: List<SlotInfo> = emptyList()

    // ------------------------------------------------------------------
    // Settings (global, not per-slot)
    // ------------------------------------------------------------------

    private lateinit var settingsStore: SettingsStore
    private var settings = com.github.kusa233.tablet.persistence.AppSettingsData()

    // ------------------------------------------------------------------
    // Game state (initialised when a slot starts)
    // ------------------------------------------------------------------

    /** True once a run is active (embedded server + client are live). */
    var gameStarted = false
        private set

    /** True once the network client is usable (roster can be polled). */
    @Volatile
    var clientReady = false
        private set
    private var currentSlot = 0

    lateinit var patients: PatientManager
        private set

    /** Network connection to the simulation server (roster + commands). */
    lateinit var client: SimulationClient
        private set

    /** The integrated server hosted in this process while a run is active. */
    private var embedded: EmbeddedSimulationServer? = null

    /** True while the pause menu is open (simulation paused server-side). */
    private var paused = false
    private var pauseIndex = 0
    lateinit var batch: SpriteBatch
        private set
    private lateinit var bloodStore: BloodResultStore
    private lateinit var levelStore: LevelStore
    private lateinit var scene: RoomScene

    /** Current level state, kept in sync for saving. */
    @Volatile
    private var currentLevel: LevelData = LevelData()

    /** Throttle for the periodic level save (seconds since the last one). */
    private var levelSaveTimer = 0f

    /** Level data waiting for the scene so the player position can be applied. */
    @Volatile
    private var pendingPlayerRestore: LevelData? = null

    /** Admissions made this session (submitted or benched), for room-capacity checks. */
    private val admittedThisSession = java.util.concurrent.atomic.AtomicInteger()

    /** Ids restored from disk: these patients start already lying in bed. */
    private val restored = java.util.Collections.synchronizedSet(HashSet<java.util.UUID>())
    private var patientCounter = 0

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineName("tablet-ui-io"))

    private var white: Texture? = null
    private var wasRightDown = false
    private var wasLeftDown = false
    /** Menu-side click edge detector (separate from the game world's). */
    private var wasMenuLeftDown = false
    /** Game-side ESC edge detector (keyboard auto-repeat would re-toggle). */
    private var wasGameEscDown = false

    // HUD button rectangles (window pixels, y up).
    private var btnAmbulance = Rectangle()
    private var btnSave = Rectangle()

    // Menu item hit rects, rebuilt each frame by the active menu renderer.
    private val itemRects = ArrayList<Pair<Rectangle, () -> Unit>>()

    private var devWindowOpen = false

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    override fun create() {
        instance = this

        batch = SpriteBatch()
        white = Pixmap(1, 1, Pixmap.Format.RGBA8888).let { pm ->
            pm.setColor(1f, 1f, 1f, 1f)
            pm.fill()
            Texture(pm).also { pm.dispose() }
        }
        settingsStore = SettingsStore()
        settings = settingsStore.load()
        applyDisplayMode()

        // Debug properties auto-start a run so the automated checks can use
        // the overlays without navigating the menu (-Dtablet.slot picks it).
        val debugAuto = System.getProperty("tablet.admit") != null ||
                System.getProperty("tablet.overlay") != null ||
                System.getProperty("tablet.blood") != null ||
                System.getProperty("tablet.shot") != null
        if (debugAuto) {
            val slot = System.getProperty("tablet.slot", "1").toIntOrNull() ?: 1
            startGame(slot)
        }
    }

    /** Apply the stored display mode (fullscreen vs windowed). */
    private fun applyDisplayMode() {
        try {
            if (settings.fullscreen) {
                Gdx.graphics.setFullscreenMode(Gdx.graphics.displayMode)
            } else {
                Gdx.graphics.setWindowedMode(1600, 900)
            }
        } catch (_: Exception) {
            // display mode changes can fail on odd setups; keep current mode
        }
    }

    // ------------------------------------------------------------------
    // Game start
    // ------------------------------------------------------------------

    /** Start (or continue) a run in the given numbered slot. */
    private fun startGame(slot: Int) {
        if (gameStarted) return
        gameStarted = true
        currentSlot = slot
        screen = Screen.GAME

        val slotDir = SaveSlots.slotDir(slotRoot, slot)
        bloodStore = BloodResultStore(slotDir.resolve("blood"))
        levelStore = LevelStore(slotDir.resolve("level.json"))

        patients = PatientManager()

        // Start the integrated server in this process; once it has bound a
        // port (fixed, or ephemeral when the fixed one is busy) connect to it.
        val embeddedServer = EmbeddedSimulationServer(
            preferredPort = System.getProperty("tablet.port", "25170").toIntOrNull()
                ?: com.github.kusa233.tablet.net.NettySimulationServer.DEFAULT_PORT,
        )
        embedded = embeddedServer

        scene = RoomScene(this)
        scene.layout(Gdx.graphics.width, Gdx.graphics.height)

        // Blood test results: snapshotted once per patient at admission.
        scene.onBloodTestRequested = { patient ->
            uiScope.launch {
                val result = bloodStore.snapshotIfAbsent(patient, client.latestTick)
                scene.bloodOverlay.open(patient, result)
            }
        }

        // IV medication computer: opened with I at a bed.
        scene.onMedicationRequested = { patient ->
            scene.medicationOverlay.open(patient)
        }
        // Dead-patient transport: drop the patient from the server roster
        // over the network; they vanish from the room immediately.
        scene.onTransportComplete = { patient ->
            client.remove(patient.id.toString())
        }

        // Boot the integrated server, connect to it (the port is only known
        // after it binds), then keep the local roster in sync with pushes.
        Thread {
            runCatching { embeddedServer.start() }
                .onFailure { println("[embedded] start failed: $it") }

            client = SimulationClient("127.0.0.1", embeddedServer.port)
            clientReady = true

            while (gameStarted && !client.ready) {
                runCatching {
                    client.connect()
                    // HELLO flips `ready` once the server answers.
                    client.hello()
                }
                if (!client.ready) Thread.sleep(500)
            }
            if (gameStarted) {
                rosterSyncThread = Thread {
                    while (gameStarted) {
                        syncRoster()
                        try {
                            Thread.sleep(50)
                        } catch (_: InterruptedException) {
                            return@Thread
                        }
                    }
                }.apply {
                    isDaemon = true
                    name = "roster-sync"
                }.also { it.start() }

                // Level bookkeeping runs client-side (slot metadata only).
                uiScope.launch {
                    val level = levelStore.load()
                    val fresh = level.createdAt.isBlank()
                    currentLevel = if (fresh) {
                        val stamped = level.copy(createdAt = LocalDateTime.now().toString())
                        levelStore.save(stamped)
                        stamped
                    } else {
                        level
                    }
                    // Restored patients get their lab snapshot right after load.
                    snapshotLabs()
                    pendingPlayerRestore = currentLevel
                }

                // Debug admissions go over the network.
                System.getProperty("tablet.admit")?.toIntOrNull()?.let { n ->
                    client.admit(n)
                }
            }
        }.apply {
            isDaemon = true
            name = "server-connect"
        }.start()

        openDevWindow()
    }

    /** Current slot's blood-result store (recreated per run). */
    private var rosterSyncThread: Thread? = null

    /**
     * Apply the server's latest roster push to the local manager. Existing
     * patients are updated in place (state refreshed, identity stable) so
     * the overlays that hold a patient reference keep seeing live values.
     */
    private fun syncRoster() {
        val incoming = client.latestPatients
        val seen = HashSet<java.util.UUID>()
        for (data in incoming) {
            val fresh = PatientCodec.fromData(data) ?: continue
            seen.add(fresh.id)
            val existing = patients.get(fresh.id)
            if (existing != null) {
                existing.updateState { fresh.bloodGas }
            } else {
                patients.add(fresh)
            }
        }
        patients.all().filter { it.id !in seen }.forEach { patients.remove(it.id) }
    }

    private fun openDevWindow() {
        if (devWindowOpen) return
        devWindowOpen = true
        val devConfig = Lwjgl3ApplicationConfiguration().apply {
            setTitle("Tablet Dev Monitor")
            setWindowedMode(620, 780)
            setForegroundFPS(30)
            useVsync(false)
            setWindowListener(DevWindowListener())
        }
        (Gdx.app as Lwjgl3Application).newWindow(DevWindow(this), devConfig)
    }

    /**
     * Admit a new patient via the network (the server generates the arrival
     * and starts simulating it; the local roster syncs on the next push).
     * Kept under the legacy name for the DevWindow / ambulance button.
     */
    fun spawnPatient(name: String, params: PhysiologyBridge.PatientParams): Patient? {
        client.admit(1)
        return patients.all().lastOrNull()
    }

    /** Make sure every current patient has a (immutable) lab snapshot. */
    private fun snapshotLabs() {
        uiScope.launch {
            patients.all().forEach { bloodStore.snapshotIfAbsent(it, client.latestTick) }
        }
    }

    /**
     * Persist the level state: which patients are in the room (the rest sit
     * on the bench when the roster exceeds the five beds) plus the player
     * position for the next session.
     */
    private fun saveLevel() {
        val active = patients.all().take(5).map { it.id.toString() }
        val next = currentLevel.copy(
            activePatients = active,
            benchedPatients = currentLevel.benchedPatients,
            playerX = scene.playerSaveX(),
            playerFacingLeft = scene.playerSaveFacingLeft(),
        )
        currentLevel = next
        uiScope.launch { levelStore.save(next) }
    }

    fun nextPatientNumber(): Int = ++patientCounter

    // ------------------------------------------------------------------
    // Frame
    // ------------------------------------------------------------------

    override fun render() {
        // Pure black background.
        Gdx.gl.glClearColor(0f, 0f, 0f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)

        val delta = Gdx.graphics.deltaTime

        when (screen) {
            Screen.GAME -> renderGame(delta)
            Screen.MENU -> renderMenu(delta)
            Screen.LOAD -> renderLoad(delta)
            Screen.SETTINGS -> renderSettings(delta)
        }

        maybeDumpFrame()
    }

    private fun renderGame(delta: Float) {
        // ESC toggles the pause menu (blocked while overlays are open: they
        // use ESC to close themselves first). A raw edge detector guards
        // against keyboard auto-repeat: holding ESC would fire repeated
        // isKeyJustPressed events and re-toggle the menu every ~500 ms,
        // which read as the pause screen "flashing" open and closed.
        val escDown = Gdx.input.isKeyPressed(Input.Keys.ESCAPE)
        val escPressed = escDown && !wasGameEscDown
        wasGameEscDown = escDown
        // Consume the key: the pause menu's handleMenuInput reads the SAME
        // isKeyJustPressed event within this frame and would close the menu
        // the instant it opens (one-frame flicker).
        var escConsumed = false
        if (escPressed) {
            if (scene.bloodOverlay.isOpen()) scene.bloodOverlay.close()
            else if (scene.monitorOverlay.isOpen()) scene.monitorOverlay.close()
            else if (scene.medicationOverlay.isOpen()) scene.medicationOverlay.close()
            else {
                togglePause()
                escConsumed = true
            }
        }

        if (paused) {
            renderPauseMenu(escConsumed)
            return
        }

        scene.syncPatients(patients.all(), restored)
        scene.update(delta)
        scene.advanceScreens(delta)

        // Periodic level save (every ~5 s): room roster + player position.
        levelSaveTimer += delta
        if (levelSaveTimer >= 5f) {
            levelSaveTimer = 0f
            saveLevel()
        }

        // Debug: open the monitor overlay immediately (-Dtablet.overlay=1).
        if (overlayDebug && !scene.monitorOverlay.isOpen()) {
            patients.all().firstOrNull()?.let { scene.monitorOverlay.open(it) }
        }
        // Debug: open the blood report for the first patient (-Dtablet.blood=1).
        if (bloodDebug && !scene.bloodOverlay.isOpen()) {
            patients.all().firstOrNull()?.let { patient ->
                uiScope.launch {
                    val result = bloodStore.snapshotIfAbsent(patient, client.latestTick)
                    scene.bloodOverlay.open(patient, result)
                }
            }
        }
        // Debug: open the IV medication computer (-Dtablet.med=1).
        if (medDebug && !scene.medicationOverlay.isOpen()) {
            patients.all().firstOrNull()?.let { scene.medicationOverlay.open(it) }
        }

        // Keep the open monitor overlay animating (scrolling ECG).
        scene.monitorOverlay.update(delta)
        scene.medicationOverlay.update(delta)

        handleGameInput()

        batch.begin()
        scene.render(batch)
        drawHud()
        scene.monitorOverlay.render(batch)
        scene.bloodOverlay.render(batch)
        scene.medicationOverlay.render(batch)
        batch.end()
    }

    /** Toggle the pause menu; the server simulation freezes while open. */
    private fun togglePause() {
        paused = !paused
        pauseIndex = 0
        itemRects.clear()
        client.setPaused(paused)
    }

    /** The ESC pause menu: RESUME / QUIT TO MENU over the frozen game. */
    private fun renderPauseMenu(escConsumed: Boolean) {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        itemRects.clear()

        batch.begin()
        // Draw the frozen game behind a dark veil.
        scene.render(batch)
        batch.setColor(0f, 0f, 0f, 0.72f)
        batch.draw(white ?: run { batch.end(); return }, 0f, 0f, w, h)
        batch.setColor(1f, 1f, 1f, 1f)

        val title = "PAUSED"
        drawMenuText(batch, title, w / 2 - menuTextWidth(title, 8f) / 2, h * 0.66f, 8f, Color(0.94f, 0.97f, 0.95f, 1f))
        drawMenuText(
            batch, "SIMULATION FROZEN", w / 2 - menuTextWidth("SIMULATION FROZEN", 1.8f) / 2, h * 0.60f, 1.8f,
            Color(0.55f, 0.66f, 0.58f, 1f)
        )

        val items: List<Pair<String, () -> Unit>> = listOf(
            "RESUME" to { togglePause() },
            "QUIT TO MENU" to { quitToMenu() },
        )
        val itemW = w * 0.30f
        val itemH = 84f
        var iy = h * 0.46f
        for ((i, item) in items.withIndex()) {
            val rect = Rectangle(w / 2 - itemW / 2, iy, itemW, itemH)
            itemRects.add(rect to item.second)
            drawMenuItem(rect, item.first, i == pauseIndex, "> ")
            iy -= itemH + 30f
        }
        drawMenuText(
            batch, "ARROWS SELECT - ENTER CONFIRM - ESC RESUME",
            w / 2 - menuTextWidth("ARROWS SELECT - ENTER CONFIRM - ESC RESUME", 1.5f) / 2, iy + 10f, 1.5f,
            Color(0.38f, 0.46f, 0.40f, 1f)
        )
        batch.end()

        // ESC while paused only resumes — but not on the same frame the menu
        // opened (the opening keypress is still "just pressed" this frame
        // and would close the menu instantly, the one-frame flicker).
        handleMenuInput(
            items.size,
            { idx -> items[idx].second.invoke() },
            { if (!escConsumed) togglePause() },
            pauseIndex,
            { pauseIndex = it },
        )
    }

    /**
     * Leave the run: save everything (server flush + level state), stop the
     * integrated server (releases the port) and return to the main menu.
     */
    private fun quitToMenu() {
        paused = false
        runCatching { client.saveAll() }
        saveLevel()
        runCatching { client.close() }
        runCatching { embedded?.stop() }
        embedded = null
        patients = PatientManager()
        restored.clear()
        admittedThisSession.set(0)
        clientReady = false
        // Reset the overlays so the next run starts clean.
        runCatching { scene.dispose() }
        screen = Screen.MENU
        menuIndex = 0
        itemRects.clear()
    }

    // ------------------------------------------------------------------
    // Optional framebuffer dump for verification (system property
    // -Dtablet.shot=<png path>; writes one native-resolution frame).
    // ------------------------------------------------------------------

    private val shotPath: String? = System.getProperty("tablet.shot")
    private var frames = 0
    private var dumped = false
    private var overlayDebug = System.getProperty("tablet.overlay") != null
    private var bloodDebug = System.getProperty("tablet.blood") != null
    private var medDebug = System.getProperty("tablet.med") != null
    private var secondShotAt = 0L
    private var secondShotDone = false
    private val startNanos = System.nanoTime()

    private fun maybeDumpFrame() {
        val path = shotPath ?: return
        frames++
        if (frames == 1) return
        // Dump once, ~9 s in, so arrivals have walked in and climbed on.
        if ((System.nanoTime() - startNanos) / 1e9 < 9.0) return
        if (dumped) return
        dumped = true
        secondShotAt = startNanos + 9_600_000_000L
        val w = Gdx.graphics.backBufferWidth
        val h = Gdx.graphics.backBufferHeight
        val pm = com.badlogic.gdx.utils.ScreenUtils.getFrameBufferPixmap(0, 0, w, h)
        com.badlogic.gdx.graphics.PixmapIO.writePNG(Gdx.files.absolute(path), pm, java.util.zip.Deflater.DEFAULT_COMPRESSION, true)
        pm.dispose()
        com.github.kusa233.tablet.render2d.PixelArt.debugDumpSheet(path.replace(".png", "-sheet.png"))
        println("SHOT $w x $h -> $path  patients=${if (gameStarted) patients.size else 0} " +
                (if (gameStarted) scene.debugState() else ""))
    }

    // ------------------------------------------------------------------
    // Input
    // ------------------------------------------------------------------

    private fun handleGameInput() {
        val rightDown = Gdx.input.isButtonPressed(Input.Buttons.RIGHT)
        val leftDown = Gdx.input.isButtonPressed(Input.Buttons.LEFT)

        if (rightDown && !wasRightDown) {
            when {
                scene.bloodOverlay.isOpen() -> scene.bloodOverlay.close()
                scene.monitorOverlay.isOpen() -> scene.monitorOverlay.close()
                else -> scene.handleRightClick(
                    Gdx.input.x.toFloat(),
                    Gdx.input.y.toFloat()
                )
            }
        }
        if (leftDown && !wasLeftDown) {
            if (scene.bloodOverlay.isOpen()) {
                // Only the tab bar reacts to the mouse: clicking INFO/BLOOD
                // switches the tab; paging stays on the keyboard.
                scene.bloodOverlay.handleTabClick(
                    Gdx.input.x.toFloat(), Gdx.input.y.toFloat()
                )
            } else if (!scene.monitorOverlay.isOpen()) {
                handleLeftClick(Gdx.input.x.toFloat(), Gdx.input.y.toFloat())
            }
        }
        // Keyboard paging for the patient chart: LEFT/RIGHT wrap through
        // tabs and pages. The mouse never pages.
        if (scene.bloodOverlay.isOpen()) {
            if (Gdx.input.isKeyJustPressed(Input.Keys.RIGHT)) scene.bloodOverlay.nextPage()
            if (Gdx.input.isKeyJustPressed(Input.Keys.LEFT)) scene.bloodOverlay.prevPage()
        }
        if (Gdx.input.isKeyJustPressed(Input.Keys.I) &&
            !scene.bloodOverlay.isOpen() && !scene.monitorOverlay.isOpen() &&
            !scene.medicationOverlay.isOpen() && !paused
        ) {
            scene.tryOpenMedication()
        }
        // T key at a bed: transport a DEAD patient out of the room.
        if (Gdx.input.isKeyJustPressed(Input.Keys.T) && !scene.medicationOverlay.isOpen() && !paused) {
            scene.transportDeadAtPlayer()
        }
        // C key at a bed: 360 J defibrillation, sent over the network (only
        // meaningful while the patient is in VF; the server ignores dead ones).
        if (Gdx.input.isKeyJustPressed(Input.Keys.C) && !scene.medicationOverlay.isOpen() && !paused) {
            val target = scene.patientAtPlayer()
            if (target != null && target.bloodGas.vfTicks() >= 0) {
                client.defibrillate(target.id.toString())
            }
        }
        // (ESC handling lives in renderGame: overlays close first, otherwise
        // the pause menu toggles.)
        // Medication computer keys: UP/DOWN navigate, ENTER injects.
        if (scene.medicationOverlay.isOpen()) {
            if (Gdx.input.isKeyJustPressed(Input.Keys.UP)) scene.medicationOverlay.navigate(-1)
            if (Gdx.input.isKeyJustPressed(Input.Keys.DOWN)) scene.medicationOverlay.navigate(1)
            if (Gdx.input.isKeyJustPressed(Input.Keys.ENTER) ||
                Gdx.input.isKeyJustPressed(Input.Keys.SPACE)
            ) {
                scene.medicationOverlay.inject()
            }
        }

        wasRightDown = rightDown
        wasLeftDown = leftDown
    }

    private fun handleLeftClick(px: Float, py: Float) {
        // Convert to window coords with y up (Gdx.input.y is y down).
        val x = px
        val y = Gdx.graphics.height - py
        if (btnAmbulance.contains(x, y)) {
            // Admissions go over the network; the server cycles archetypes.
            client.admit(1)
        } else if (btnSave.contains(x, y)) {
            uiScope.launch { client.saveAll() }
            saveLevel()
        }
    }

    // ------------------------------------------------------------------
    // Menus
    // ------------------------------------------------------------------

    /** Menu keyboard/mouse input, shared by all non-game screens. */
    /**
     * Shared menu keyboard/mouse input. The selection index defaults to
     * [menuIndex]; other screens (pause) pass their own index + setter.
     */
    private fun handleMenuInput(
        itemCount: Int,
        onConfirm: (Int) -> Unit,
        onBack: () -> Unit,
        selection: Int = menuIndex,
        setSelection: (Int) -> Unit = { menuIndex = it },
    ) {
        val leftDown = Gdx.input.isButtonPressed(Input.Buttons.LEFT)
        val up = Gdx.input.isKeyJustPressed(Input.Keys.UP) || Gdx.input.isKeyJustPressed(Input.Keys.W)
        val down = Gdx.input.isKeyJustPressed(Input.Keys.DOWN) || Gdx.input.isKeyJustPressed(Input.Keys.S)
        val confirm = Gdx.input.isKeyJustPressed(Input.Keys.ENTER) || Gdx.input.isKeyJustPressed(Input.Keys.SPACE)
        val back = Gdx.input.isKeyJustPressed(Input.Keys.ESCAPE)

        if (up) setSelection((selection - 1 + itemCount) % itemCount)
        if (down) setSelection((selection + 1) % itemCount)
        if (confirm && itemCount > 0) onConfirm(selection.coerceIn(0, itemCount - 1))
        if (back) onBack()

        // Click edge detection with a MENU-OWNED edge state: the game world
        // updates wasLeftDown on its own path, so reusing it here would fire
        // every frame while the button is held (LOAD SAVE flicker bug).
        val leftDownNow = leftDown && !wasMenuLeftDown
        wasMenuLeftDown = leftDown
        if (leftDownNow) {
            for ((rect, action) in itemRects) {
                val mx = Gdx.input.x.toFloat()
                val my = Gdx.graphics.height - Gdx.input.y.toFloat()
                if (rect.contains(mx, my)) {
                    action?.invoke()
                    break
                }
            }
        }
    }

    private fun renderMenu(delta: Float) {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        itemRects.clear()

        // Background.
        batch.setColor(0.035f, 0.05f, 0.055f, 1f)
        batch.begin()
        batch.draw(white ?: return, 0f, 0f, w, h)
        // Accent stripes on the left edge.
        batch.setColor(0.20f, 0.55f, 0.38f, 1f)
        batch.draw(white ?: return, 60f, h - 620f, 8f, 470f)
        batch.setColor(1f, 1f, 1f, 1f)

        // ---- Wordmark (left) ----
        val title = "TABLET"
        val titleScale = 16f
        val titleW = menuTextWidth(title, titleScale)
        val titleX = 150f
        val titleY = h * 0.62f
        drawMenuText(batch, title, titleX, titleY, titleScale, Color(0.94f, 0.97f, 0.95f, 1f))
        // Underline accent.
        batch.setColor(0.20f, 0.75f, 0.45f, 1f)
        batch.draw(white ?: return, titleX, titleY - 26f, titleW, 6f)
        drawMenuText(
            batch, "POISONING RESUSCITATION SIMULATOR", titleX, titleY - 60f, 2.2f,
            Color(0.55f, 0.66f, 0.58f, 1f)
        )
        drawMenuText(
            batch, "VERSION 1.0", titleX, 60f, 1.6f,
            Color(0.40f, 0.48f, 0.42f, 1f)
        )

        // ---- Items (right) ----
        val items: List<Pair<String, () -> Unit>> = listOf(
            "NEW GAME" to { startNewGame() },
            "LOAD SAVE" to { screen = Screen.LOAD; loadIndex = 0; slots = SaveSlots.list(slotRoot); armedDeleteSlot = -1 },
            "SETTINGS" to { screen = Screen.SETTINGS; settingsIndex = 0 },
            "EXIT GAME" to { Gdx.app.exit() },
        )
        val itemX = w * 0.58f
        val itemW = w * 0.34f
        val itemH = 92f
        var iy = h * 0.72f
        for ((i, item) in items.withIndex()) {
            val rect = Rectangle(itemX, iy, itemW, itemH)
            itemRects.add(rect to item.second)
            drawMenuItem(rect, item.first, i == menuIndex, "> ")
            iy -= itemH + 34f
        }
        menuIndex = menuIndex.coerceIn(0, items.size - 1)

        // Footer hint.
        drawMenuText(
            batch, "ARROWS SELECT - ENTER CONFIRM - CLICK WORKS TOO", itemX, iy + 4f, 1.6f,
            Color(0.38f, 0.46f, 0.40f, 1f)
        )
        batch.end()

        // Menu keyboard/mouse (no batch in flight).
        handleMenuInput(items.size, { idx -> items[idx].second.invoke() }, {})
    }

    private fun renderLoad(delta: Float) {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        itemRects.clear()

        batch.setColor(0.035f, 0.05f, 0.055f, 1f)
        batch.begin()
        batch.draw(white ?: return, 0f, 0f, w, h)

        drawMenuText(batch, "LOAD SAVE", 150f, h - 140f, 6f, Color(0.94f, 0.97f, 0.95f, 1f))

        // The selectable list: one entry per slot + BACK at the end.
        val rows = mutableListOf<Triple<String, (() -> Unit)?, Boolean>>() // label, action, isDelete
        if (slots.isEmpty()) {
            rows.add(Triple("NO SAVES FOUND", null, false))
        }
        for (slot in slots) {
            val date = formatCreatedAt(slot.createdAt)
            rows.add(Triple(
                "SAVE #${slot.number}  $date  PATIENTS: ${slot.patientCount}",
                { startGame(slot.number) },
                false,
            ))
            rows.add(Triple(
                "      DELETE SAVE #${slot.number}" + if (armedDeleteSlot == slot.number) "  -  CONFIRM?" else "",
                { deleteSlot(slot.number) },
                true,
            ))
        }
        rows.add(Triple("BACK", { screen = Screen.MENU; menuIndex = 1 }, false))

        // Render + rects; keyboard selection maps onto rows (delete rows are
        // skipped by UP/DOWN but reachable by mouse).
        val itemX = 220f
        val itemW = w * 0.62f
        var iy = h - 240f
        val selectables = mutableListOf<Int>()
        val actions = mutableListOf<() -> Unit>()
        for ((i, row) in rows.withIndex()) {
            val isDelete = row.third
            val rect = Rectangle(itemX, iy, itemW, 62f)
            val selected = !isDelete && loadIndex == selectables.size
            val armed = isDelete && armedDeleteSlot >= 0
            drawLoadRow(rect, row.first, row.second, selected, armed, isDelete)
            if (!isDelete) {
                val action = row.second
                itemRects.add(rect to (action ?: {}))
                selectables.add(i)
                actions.add(action ?: {})
            } else {
                // DELETE rows: the WHOLE row is the hit area (the label sits
                // on the left), so clicking the visible text works.
                val slotNo = slotAtLoadRow(i)
                itemRects.add(rect to { deleteSlot(slotNo) })
            }
            iy -= 78f
        }
        loadIndex = loadIndex.coerceIn(0, (selectables.size - 1).coerceAtLeast(0))

        // Keyboard: UP/DOWN move through selectable rows; ENTER loads; D deletes.
        val up = Gdx.input.isKeyJustPressed(Input.Keys.UP) || Gdx.input.isKeyJustPressed(Input.Keys.W)
        val down = Gdx.input.isKeyJustPressed(Input.Keys.DOWN) || Gdx.input.isKeyJustPressed(Input.Keys.S)
        val confirm = Gdx.input.isKeyJustPressed(Input.Keys.ENTER) || Gdx.input.isKeyJustPressed(Input.Keys.SPACE)
        val back = Gdx.input.isKeyJustPressed(Input.Keys.ESCAPE)
        val del = Gdx.input.isKeyJustPressed(Input.Keys.D) || Gdx.input.isKeyJustPressed(Input.Keys.DEL)
        if (up) loadIndex = (loadIndex - 1 + selectables.size) % selectables.size.coerceAtLeast(1)
        if (down) loadIndex = (loadIndex + 1) % selectables.size.coerceAtLeast(1)
        val selectedSlot = slots.getOrNull(loadIndex)
        if (confirm && selectables.isNotEmpty()) {
            if (loadIndex < selectables.size - 1 || slots.isEmpty()) {
                if (slots.isEmpty()) screen = Screen.MENU else startGame(slots[loadIndex.coerceAtMost(slots.size - 1)].number)
            } else {
                screen = Screen.MENU
                menuIndex = 1
            }
        }
        if (del && selectedSlot != null) deleteSlot(selectedSlot.number)
        if (back) {
            screen = Screen.MENU
            menuIndex = 1
            armedDeleteSlot = -1
        }

        // Footer hint.
        drawMenuText(
            batch, "ENTER LOAD - D DELETE - ESC BACK", 220f, 80f, 1.6f,
            Color(0.38f, 0.46f, 0.40f, 1f)
        )
        batch.end()

        // Mouse: left click routes through the rects collected above, with
        // the menu-owned edge detector (see handleMenuInput).
        val leftNow = Gdx.input.isButtonPressed(Input.Buttons.LEFT) && !wasMenuLeftDown
        wasMenuLeftDown = Gdx.input.isButtonPressed(Input.Buttons.LEFT)
        if (leftNow) {
            val mx = Gdx.input.x.toFloat()
            val my = Gdx.graphics.height - Gdx.input.y.toFloat()
            for ((rect, action) in itemRects) {
                if (rect.contains(mx, my)) {
                    action?.invoke()
                    break
                }
            }
        }
    }

    /** Slot number of the row at [rowIndex] in the load list (or -1). */
    private fun slotAtLoadRow(rowIndex: Int): Int {
        // rows list: for each slot, two entries (load, delete), then BACK.
        val slotIndex = (rowIndex - 1) / 2
        return slots.getOrNull(slotIndex)?.number ?: -1
    }

    private fun deleteSlot(number: Int) {
        if (armedDeleteSlot != number) {
            // First press arms the delete (two-step confirmation).
            armedDeleteSlot = number
            return
        }
        armedDeleteSlot = -1
        SaveSlots.delete(slotRoot, number)
        slots = SaveSlots.list(slotRoot)
    }

    private fun startNewGame() {
        val slot = SaveSlots.nextFree(slotRoot)
        startGame(slot)
    }

    private fun renderSettings(delta: Float) {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        itemRects.clear()

        batch.setColor(0.035f, 0.05f, 0.055f, 1f)
        batch.begin()
        batch.draw(white ?: return, 0f, 0f, w, h)

        drawMenuText(batch, "SETTINGS", 150f, h - 140f, 6f, Color(0.94f, 0.97f, 0.95f, 1f))

        val items: List<Pair<String, () -> Unit>> = listOf(
            ("FULLSCREEN: " + if (settings.fullscreen) "ON" else "OFF") to {
                settings = settings.copy(fullscreen = !settings.fullscreen)
                settingsStore.save(com.github.kusa233.tablet.persistence.AppSettingsData(settings.fullscreen))
                applyDisplayMode()
            },
            "BACK" to { screen = Screen.MENU; menuIndex = 2 },
        )
        val itemX = w * 0.4f
        val itemW = w * 0.4f
        var iy = h * 0.6f
        for ((i, item) in items.withIndex()) {
            val rect = Rectangle(itemX, iy, itemW, 84f)
            itemRects.add(rect to item.second)
            drawMenuItem(rect, item.first, i == menuIndex, "> ")
            iy -= 120f
        }
        menuIndex = menuIndex.coerceIn(0, items.size - 1)

        drawMenuText(
            batch, "ARROWS SELECT - ENTER CONFIRM", itemX, iy + 30f, 1.6f,
            Color(0.38f, 0.46f, 0.40f, 1f)
        )
        batch.end()

        handleMenuInput(items.size, { idx -> items[idx].second.invoke() }, { screen = Screen.MENU; menuIndex = 2 })
    }

    /** Format the stored ISO creation time as a short readable stamp. */
    private fun formatCreatedAt(iso: String): String {
        if (iso.isBlank()) return "-"
        return runCatching {
            LocalDateTime.parse(iso).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        }.getOrElse { iso.take(16) }
    }

    // ------------------------------------------------------------------
    // Menu drawing primitives (pixel 5x7 font through the batch)
    // ------------------------------------------------------------------

    private fun menuTextWidth(text: String, scale: Float): Float = PixelFont5x7Batch.width(text, scale)

    private fun drawMenuText(batch: SpriteBatch, text: String, x: Float, y: Float, scale: Float, color: Color) {
        PixelFont5x7Batch.draw(batch, text, x, y, scale, color)
    }

    private fun drawMenuItem(rect: Rectangle, label: String, selected: Boolean, prefix: String) {
        val t = white ?: return
        if (selected) {
            batch.setColor(0.10f, 0.24f, 0.17f, 1f)
            batch.draw(t, rect.x, rect.y, rect.width, rect.height)
            batch.setColor(0.20f, 0.75f, 0.45f, 1f)
            batch.draw(t, rect.x, rect.y, 6f, rect.height)
        }
        val color = if (selected) Color(0.95f, 0.98f, 0.95f, 1f) else Color(0.55f, 0.64f, 0.57f, 1f)
        val text = if (selected) prefix + label else label
        val ty = rect.y + (rect.height - 7f * 3f) / 2f
        drawMenuText(batch, text, rect.x + 24f, ty, 3f, color)
    }

    private fun drawLoadRow(
        rect: Rectangle, label: String, action: (() -> Unit)?,
        selected: Boolean, armed: Boolean, isDelete: Boolean,
    ) {
        val t = white ?: return
        if (selected && !isDelete) {
            batch.setColor(0.10f, 0.24f, 0.17f, 1f)
            batch.draw(t, rect.x, rect.y, rect.width, rect.height)
        }
        val color = when {
            armed -> Color(0.85f, 0.30f, 0.22f, 1f)
            isDelete -> Color(0.50f, 0.42f, 0.40f, 1f)
            selected -> Color(0.95f, 0.98f, 0.95f, 1f)
            else -> Color(0.62f, 0.70f, 0.63f, 1f)
        }
        drawMenuText(batch, label, rect.x + 12f, rect.y + (rect.height - 7f * 2.2f) / 2f, 2.2f, color)
    }

    // ------------------------------------------------------------------
    // In-game HUD
    // ------------------------------------------------------------------

    private fun drawHud() {
        val bar = 2f

        // Buttons (bottom-left of the window, inside/below the scene):
        // generously sized with the finer 5x7 font for readability.
        val bw = 340f
        val bh = 52f
        val by = (scene.offsetY - bh - 14f).coerceAtLeast(6f)
        btnAmbulance.set(20f, by, bw, bh)
        btnSave.set(20f + bw + 20f, by, 220f, bh)
        drawPixelButton(btnAmbulance, "AMBULANCE ARRIVAL", bar)
        drawPixelButton(btnSave, "SAVE NOW", bar)
    }

    private fun drawPixelButton(r: Rectangle, label: String, bar: Float) {
        val t = white ?: return
        // Filling + border in the pixel style.
        batch.setColor(0.12f, 0.18f, 0.16f, 1f)
        batch.draw(t, r.x, r.y, r.width, r.height)
        batch.setColor(0.45f, 0.62f, 0.56f, 1f)
        batch.draw(t, r.x, r.y, r.width, bar)
        batch.draw(t, r.x, r.y + r.height - bar, r.width, bar)
        batch.draw(t, r.x, r.y, bar, r.height)
        batch.draw(t, r.x + r.width - bar, r.y, bar, r.height)
        // Label centred in the button (fine 5x7 pixel glyphs).
        val lw = PixelFont5x7Batch.width(label, 2.2f)
        val tx = r.x + (r.width - lw) / 2f
        val ty = r.y + (r.height - 7f * 2.2f) / 2f
        PixelFont5x7Batch.draw(batch, label, tx, ty, 2.2f, Color(0.92f, 0.97f, 0.93f, 1f))
    }

    /**
     * Character input for the medication search box. Installed as an input
     * processor in create(); key events also flow through polling in
     * handleGameInput, so this only handles typed text.
     */
    private val inputRouter = object : com.badlogic.gdx.InputAdapter() {
        override fun keyTyped(character: Char): Boolean {
            if (gameStarted && screen == Screen.GAME &&
                scene.medicationOverlay.isOpen()
            ) {
                scene.medicationOverlay.typeChar(character)
                return true
            }
            return false
        }
    }

    override fun resize(width: Int, height: Int) {
        if (gameStarted) scene.resize(width, height)
    }

    override fun dispose() {
        batch.dispose()
        if (gameStarted) scene.dispose()
        white?.dispose()
        PixelFont2d.dispose()
        PixelFont5x7Batch.dispose()
    }
}