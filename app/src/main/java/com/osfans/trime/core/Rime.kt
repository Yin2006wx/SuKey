/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.core

import androidx.annotation.Keep
import com.osfans.trime.BuildConfig
import com.osfans.trime.core.data.DataManager
import com.osfans.trime.core.data.UserDataManager
import com.osfans.trime.data.opencc.OpenCCDictManager
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.ime.core.InlinePreeditMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.minutes

/**
 * Rime JNI and instance methods
 *
 * @see [librime](https://github.com/rime/librime)
 */
class Rime :
    RimeApi,
    RimeLifecycleOwner {
    private val lifecycleRegistry = RimeLifecycleRegistry()
    override val lifecycle get() = lifecycleRegistry

    override val messageFlow = messageFlow_.asSharedFlow()

    override val isReady: Boolean
        get() = lifecycle.currentState == RimeLifecycle.State.READY

    @Volatile
    override var schemaCached = RimeSchema.Empty
        private set

    @Volatile
    override var statusCached = StatusProto()
        private set

    @Volatile
    override var compositionCached = CompositionProto()
        private set

    @Volatile
    override var hasMenu: Boolean = false
        private set

    @Volatile
    override var paging: Boolean = false
        private set

    private val runtimeOptionCache = ConcurrentHashMap<String, Boolean>()

    private val sharedInputStatePref = AppPrefs.defaultInstance().general.sharedInputState

    @Volatile
    private var sharedInputState: AppPrefs.General.SharedInputState = sharedInputStatePref.getValue()

    @field:Keep
    @Suppress("unused")
    private val sharedInputStateListener =
        PreferenceDelegate.OnChangeListener<AppPrefs.General.SharedInputState> { _, value ->
            sharedInputState = value
        }

    /** Input context requested by the IME, kept across maintenance for restoration. */
    private var requestedContext = InputContextRequest(pkgName = null, privateMode = false)

    /**
     * Session active in the native pool, or null when the native sessions were
     * dropped. A null [ActiveSession.target] is the shared session.
     */
    @Volatile
    private var activeSession: ActiveSession? = null

    /** ASCII mode to put back when the forced one is released. */
    private var asciiBeforeForce: Boolean? = null

    /** `app_options` of the deployed `default` config, loaded on first use. */
    private var appOptions: Map<String, Map<String, Boolean>>? = null

    private val dispatcher =
        RimeDispatcher(
            object : RimeDispatcher.RimeController {
                override fun nativeStartup() {
                    startRime(false)
                    lifecycleRegistry.emitEvent(RimeLifecycle.Event.ON_READY)
                }

                override fun nativeFinalize() {
                    exitRimeAndDropSessions()
                }
            },
        )

    private val lock = Mutex()

    private val inlinePreeditModePref = AppPrefs.defaultInstance().general.inlinePreeditMode
    private val asciiSwitchTipsPref = AppPrefs.defaultInstance().general.asciiSwitchTips

    @Volatile
    private var inlinePreeditMode: InlinePreeditMode = inlinePreeditModePref.getValue()

    @Volatile
    private var showAsciiSwitchTips: Boolean = asciiSwitchTipsPref.getValue()

    @field:Keep
    @Suppress("unused")
    private val inlinePreeditModeListener =
        PreferenceDelegate.OnChangeListener<InlinePreeditMode> { _, value ->
            inlinePreeditMode = value
        }

    @field:Keep
    @Suppress("unused")
    private val asciiSwitchTipsListener =
        PreferenceDelegate.OnChangeListener<Boolean> { _, value ->
            showAsciiSwitchTips = value
        }

    private var asciiSwitchTipsJob: Job? = null
    private var suppressAsciiTips = false
    private var isNullInputType = true
    private var lastAsciiTipsText = ""
    private var pagingMode = false

    init {
        if (lifecycle.currentState != RimeLifecycle.State.STOPPED) {
            throw IllegalStateException("Rime has already been created!")
        }
        sharedInputStatePref.registerOnChangeListener(sharedInputStateListener)
        inlinePreeditModePref.registerOnChangeListener(inlinePreeditModeListener)
        asciiSwitchTipsPref.registerOnChangeListener(asciiSwitchTipsListener)
    }

    private suspend inline fun <T> withRimeContext(crossinline block: suspend () -> T): T = withContext(dispatcher) {
        block()
    }

    /**
     * Runs [block] on the rime thread with an active session, recreating the
     * requested one if a maintenance round dropped it. Returns [default] when
     * activation fails.
     */
    private suspend inline fun <T> withInputSession(default: T, crossinline block: suspend () -> T): T = withRimeContext {
        if (ensureInputSession()) block() else default
    }

    override suspend fun isEmpty(): Boolean = withInputSession(true) {
        getCurrentRimeSchema() == ".default" // 無方案
    }

    override suspend fun deploy() = lock.withLock {
        UserDataManager.sync()
        val deployFinished = CompletableDeferred<Boolean>()
        val deployHandler: (RimeMessage<*>) -> Unit = { message ->
            if (message is RimeMessage.DeployMessage) {
                when (message.data) {
                    RimeMessage.DeployMessage.State.Start -> Unit

                    RimeMessage.DeployMessage.State.Success -> {
                        deployFinished.complete(true)
                    }

                    RimeMessage.DeployMessage.State.Failure -> {
                        deployFinished.complete(false)
                    }
                }
            }
        }
        registerRimeMessageHandler(deployHandler)
        var engineRunning = false
        try {
            val maintenanceStarted =
                withRimeContext {
                    exitRimeAndDropSessions()
                    val started = startRime(true)
                    engineRunning = true
                    started
                }
            if (maintenanceStarted) {
                val success =
                    withContext(Dispatchers.IO) {
                        withTimeout(5.minutes) {
                            deployFinished.await()
                        }
                    }
                check(success) { "Rime deploy failed" }
            }
        } finally {
            if (engineRunning) {
                withRimeContext {
                    joinRimeMaintenanceThread()
                    restoreRequestedSession()
                }
            }
            unregisterRimeMessageHandler(deployHandler)
        }
    }

    override suspend fun updateConfig() = lock.withLock {
        withRimeContext {
            exitRimeAndDropSessions()
            startRime(false)
            joinRimeMaintenanceThread()
            restoreRequestedSession()
        }
    }

    override suspend fun syncUserData(): Boolean = lock.withLock {
        UserDataManager.sync()
        // RimeSyncUserData schedules maintenance asynchronously and returns once the
        // worker is started. Wait for DeployMessage so callers (e.g. export) only
        // proceed after sync/<installation_id>/ has been written.
        val syncFinished = CompletableDeferred<Boolean>()
        val syncHandler: (RimeMessage<*>) -> Unit = { message ->
            if (message is RimeMessage.DeployMessage) {
                when (message.data) {
                    RimeMessage.DeployMessage.State.Success -> syncFinished.complete(true)
                    RimeMessage.DeployMessage.State.Failure -> syncFinished.complete(false)
                    else -> {}
                }
            }
        }
        registerRimeMessageHandler(syncHandler)
        val syncOk =
            try {
                val started = withRimeContext { syncAndDropSessions() }
                started && withContext(Dispatchers.IO) {
                    withTimeout(5.minutes) {
                        syncFinished.await()
                    }
                }
            } finally {
                unregisterRimeMessageHandler(syncHandler)
                withRimeContext {
                    joinRimeMaintenanceThread()
                    restoreRequestedSession()
                }
            }
        // Mirror the local user data dir back to the external tree, so the
        // userdb dumps written by the maintenance above are pushed out.
        return syncOk && UserDataManager.sync()
    }

    override suspend fun processKey(
        value: Int,
        modifiers: UInt,
        isVirtual: Boolean,
    ): Boolean = withInputSession(false) {
        processKeyInner(value, modifiers.toInt(), isVirtual)
    }

    override suspend fun processKey(
        value: KeyValue,
        modifiers: KeyModifiers,
        isVirtual: Boolean,
    ): Boolean = withInputSession(false) {
        processKeyInner(value.value, modifiers.toInt(), isVirtual)
    }

    override suspend fun simulateKeySequence(sequence: String): Boolean = withInputSession(false) {
        Timber.d("simulateKeySequence: $sequence")
        if (simulateRimeKeySequence(sequence)) {
            val commit = getRimeCommit()
            val input = getRimeRawInput()
            if (!commit.text.isNullOrEmpty() || input.isNotEmpty()) {
                emitResponse(commit)
                true
            } else {
                emitResponse(CommitProto(sequence))
                false
            }
        } else {
            false
        }.also { Timber.d("simulateKeySequence ${if (it) "success" else "failed"}") }
    }

    override suspend fun selectCandidate(idx: Int, global: Boolean): Boolean = withInputSession(false) {
        selectRimeCandidate(idx, global).also { emitResponse() }
    }

    override suspend fun deleteCandidate(idx: Int, global: Boolean): Boolean = withInputSession(false) {
        deleteRimeCandidate(idx, global).also { emitResponse() }
    }

    override suspend fun changeCandidatePage(backward: Boolean): Boolean = withInputSession(false) {
        changeRimeCandidatePage(backward).also { emitResponse() }
    }

    override suspend fun moveCursorPos(position: Int) = withInputSession(Unit) {
        setRimeCaretPos(position)
        emitResponse()
    }

    override suspend fun availableSchemata(): Array<SchemaItem> = withInputSession(emptyArray()) {
        getAvailableRimeSchemaList()
    }

    override suspend fun enabledSchemata(): Array<SchemaItem> = withInputSession(emptyArray()) {
        getSelectedRimeSchemaList()
    }

    override suspend fun setEnabledSchemata(schemaIds: Array<String>) = withInputSession(false) {
        selectRimeSchemas(schemaIds)
    }

    override suspend fun selectedSchemata(): Array<SchemaItem> = withInputSession(emptyArray()) {
        getRimeSchemaList()
    }

    override suspend fun selectedSchemaId(): String = withInputSession("") {
        getCurrentRimeSchema()
    }

    override suspend fun selectSchema(schemaId: String) = withInputSession(false) {
        selectRimeSchema(schemaId).also { selected ->
            if (selected) {
                val status = getRimeStatus()
                statusCached = status
                updateSchemaCached(status)
                lastAsciiTipsText = asciiTipsText(status)
            }
        }
    }

    override suspend fun currentSchema(): RimeSchema = withInputSession(RimeSchema.Empty) {
        RimeSchema(getCurrentRimeSchema())
    }

    override suspend fun commitComposition(): Boolean = withInputSession(false) {
        commitRimeComposition().also { if (it) emitResponse() }
    }

    override suspend fun clearComposition() = withInputSession(Unit) {
        clearRimeComposition()
        emitResponse()
    }

    override suspend fun getRawInput(): String = withInputSession("") {
        getRimeRawInput()
    }

    override suspend fun setRuntimeOption(
        option: String,
        value: Boolean,
    ): Unit = withInputSession(Unit) {
        setRimeOption(option, value)
        runtimeOptionCache[option] = getRimeOption(option)
    }

    override suspend fun getRuntimeOption(option: String): Boolean = withInputSession(false) {
        getRimeOption(option).also { runtimeOptionCache[option] = it }
    }

    override fun getCachedRuntimeOption(option: String): Boolean? {
        val status = statusCached
        return when (option) {
            ASCII_MODE -> status.isAsciiMode
            "full_shape" -> status.isFullShape
            "simplification" -> status.isSimplified
            "traditional" -> status.isTraditional
            "ascii_punct" -> status.isAsciiPunct
            else -> runtimeOptionCache[option]
        }
    }

    override suspend fun activateSession(request: InputContextRequest) {
        withRimeContext { activateSessionInternal(request) }
    }

    override fun isSessionPending(pkgName: String?): Boolean {
        val active = activeSession
        return active == null || active.target != targetSessionOf(pkgName)
    }

    override suspend fun forceAsciiMode() = withInputSession(Unit) {
        if (asciiBeforeForce == null) asciiBeforeForce = getRimeOption(ASCII_MODE)
        if (!getRimeOption(ASCII_MODE)) {
            suppressAsciiTips = true
            try {
                setRimeOption(ASCII_MODE, true)
            } finally {
                suppressAsciiTips = false
            }
            val status = getRimeStatus()
            statusCached = status
            updateSchemaCached(status)
            lastAsciiTipsText = asciiTipsText(status)
        }
    }

    override suspend fun restoreAsciiMode(): Boolean = withInputSession(false) { restoreAsciiModeInternal() }

    override suspend fun setNullInputType(value: Boolean) = withRimeContext {
        isNullInputType = value
    }

    override suspend fun getCandidates(
        startIndex: Int,
        limit: Int,
    ): Array<CandidateProto> = withInputSession(emptyArray()) {
        getRimeCandidates(startIndex, limit)
    }

    override suspend fun setCandidatePagingMode(enabled: Boolean) = withInputSession(Unit) {
        pagingMode = enabled
        emitResponse()
    }

    // client app sessions

    private data class ActiveSession(val target: String?)

    /** Only per-app mode tells apps apart; otherwise every app shares a session. */
    private fun targetSessionOf(pkgName: String?): String? = if (sharedInputState.isPerApp()) pkgName else null

    private fun activateSessionInternal(request: InputContextRequest): Boolean {
        requestedContext = request
        val target = targetSessionOf(request.pkgName)
        val active = activeSession
        if (active != null && active.target == target) {
            applyPrivateMode()
            return true
        }

        // The mode was forced for an editor of the session being left; undo it
        // there, before that session stops being the active one.
        restoreAsciiModeInternal()

        val label = target ?: "shared state"
        val result = activateRimeSession(target)
        if (result < 0) {
            // The previous session stays active, so the next focus tries again.
            Timber.w("Failed to activate session for $label")
            return false
        }
        activeSession = ActiveSession(target)
        paging = false
        runtimeOptionCache.clear()
        if (result == SESSION_CREATED && target != null) {
            // A new session starts from what librime restored (user.yaml), so
            // the app's static overrides are all that is left to apply.
            setRimeProperty("client_app", target)
            suppressAsciiTips = true
            try {
                appOptionsOf(target).forEach { (name, value) ->
                    setRimeOption(name, value)
                    runtimeOptionCache[name] = getRimeOption(name)
                }
            } finally {
                suppressAsciiTips = false
            }
        }
        applyPrivateMode()
        val action = if (result == SESSION_CREATED) "created" else "reused"
        Timber.d("Session for $label $action, pool=${rimeSessionCount()}")
        // Refresh the cached status the UI reads, and keep the mode-switch tip
        // from firing for something the user did not do.
        asciiSwitchTipsJob?.cancel()
        val status = getRimeStatus()
        statusCached = status
        updateSchemaCached(status)
        lastAsciiTipsText = asciiTipsText(status)
        emitResponse()
        return true
    }

    /**
     * Reads all of `app_options` once, when the first session needs it. A
     * deployed config is only rewritten while no session is alive, so it can be
     * kept until the sessions are dropped; a live session also pins librime's
     * own copy of the config anyway.
     */
    private fun appOptionsOf(pkgName: String): Map<String, Boolean> {
        val all = appOptions ?: loadAppOptions().also { appOptions = it }
        return all[pkgName].orEmpty()
    }

    private fun loadAppOptions(): Map<String, Map<String, Boolean>> = RimeConfig.openConfig("default").use { config ->
        config.getMap("app_options") { appPath ->
            config.getMap(appPath) { optionPath -> getBool(optionPath) }
        }
    }

    private fun restoreAsciiModeInternal(): Boolean {
        val restore = asciiBeforeForce ?: return false
        asciiBeforeForce = null
        if (getRimeOption(ASCII_MODE) != restore) {
            suppressAsciiTips = true
            try {
                setRimeOption(ASCII_MODE, restore)
            } finally {
                suppressAsciiTips = false
            }
            val status = getRimeStatus()
            statusCached = status
            updateSchemaCached(status)
            lastAsciiTipsText = asciiTipsText(status)
        }
        return true
    }

    private fun applyPrivateMode() {
        if (getRimeOption(PRIVATE_MODE) != requestedContext.privateMode) {
            setRimeOption(PRIVATE_MODE, requestedContext.privateMode)
        }
    }

    private fun exitRimeAndDropSessions() {
        exitRime()
        onSessionsDropped()
    }

    private fun syncAndDropSessions(): Boolean = try {
        syncRimeUserData()
    } finally {
        onSessionsDropped()
    }

    private fun onSessionsDropped() {
        activeSession = null
        paging = false
        hasMenu = false
        runtimeOptionCache.clear()
        // The sessions are gone, so there is nothing left to restore into; the
        // deployed configuration may have changed with them.
        asciiBeforeForce = null
        appOptions = null
    }

    private fun restoreRequestedSession() {
        activateSessionInternal(requestedContext)
    }

    private fun ensureInputSession(): Boolean {
        val active = activeSession
        if (active != null && active.target == targetSessionOf(requestedContext.pkgName)) return true
        return activateSessionInternal(requestedContext)
    }

    private fun startRime(fullCheck: Boolean): Boolean {
        DataManager.sync()
        UserDataManager.ensureDefaultCustomConfig()
        val sharedDataDir = DataManager.sharedDataDir.absolutePath
        val userDataDir = UserDataManager.userDataDir.absolutePath
        Timber.d(
            """
            Starting rime with:
            sharedDataDir: $sharedDataDir
            userDataDir: $userDataDir
            fullCheck: $fullCheck
            """.trimIndent(),
        )
        return startupRime(
            sharedDataDir,
            userDataDir,
            BuildConfig.BUILD_VERSION_NAME,
            fullCheck,
        )
    }

    private fun processKeyInner(value: Int, modifiers: Int, isVirtual: Boolean): Boolean {
        asciiSwitchTipsJob?.cancel()
        lastAsciiTipsText = asciiTipsText(statusCached)
        val handled = processRimeKey(value, modifiers)
        emitResponse()
        if (!handled) {
            dispatchRimeMessage(
                RimeMessage.KeyMessage(
                    RimeMessage.KeyMessage.Data(
                        KeyValue(value),
                        KeyModifiers.of(modifiers),
                        isVirtual,
                    ),
                ),
            )
        }
        return handled
    }

    private fun asciiTipsText(status: StatusProto): String = when {
        status.isAsciiMode -> "En"

        status.schemaName.isNotEmpty() && !status.schemaName.startsWith('.') ->
            status.schemaName.take(2)

        else -> ""
    }

    private fun emitResponse(commit: CommitProto? = null) {
        val response = getRimeResponse(pagingMode)
        val effectiveCommit = commit ?: response.commit
        if (!effectiveCommit.text.isNullOrEmpty()) {
            dispatchRimeMessage(RimeMessage.CommitTextMessage(effectiveCommit))
        }
        handlePreedit(response.composition)
        if (response.composition.length <= 0 && lastAsciiTipsText != asciiTipsText(response.status)) {
            showAsciiSwitchTips(response.status)
        }
        when (val candidates = response.candidates) {
            is Candidates.Paged -> dispatchRimeMessage(RimeMessage.PagedCandidatesMessage(candidates))
            is Candidates.Bulk -> dispatchRimeMessage(RimeMessage.BulkCandidatesMessage(candidates))
        }
        dispatchRimeMessage(RimeMessage.StatusMessage(response.status))
    }

    private fun handlePreedit(composition: CompositionProto) {
        val mode = if (isNullInputType) {
            InlinePreeditMode.DISABLE
        } else {
            inlinePreeditMode
        }
        val inlinePreedit = when (mode) {
            InlinePreeditMode.DISABLE -> ""
            InlinePreeditMode.COMPOSING_TEXT -> composition.preedit ?: ""
            InlinePreeditMode.COMMIT_TEXT_PREVIEW -> composition.commitTextPreview ?: ""
        }
        val outComposition = if (mode == InlinePreeditMode.COMPOSING_TEXT) {
            CompositionProto()
        } else {
            composition
        }
        dispatchRimeMessage(RimeMessage.InlinePreeditMessage(inlinePreedit))
        dispatchRimeMessage(RimeMessage.CompositionMessage(outComposition))
    }

    private fun handleRimeMessage(it: RimeMessage<*>) {
        when (it) {
            is RimeMessage.SchemaMessage -> {
                val status = getRimeStatus()
                statusCached = status
                if (schemaCached.schemaId != it.data.id) {
                    runtimeOptionCache.clear()
                    schemaCached = RimeSchema(it.data.id)
                }
                lastAsciiTipsText = asciiTipsText(status)
            }

            is RimeMessage.OptionMessage -> {
                runtimeOptionCache[it.data.option] = it.data.value
                // Option change won't trigger response update
                val status = getRimeStatus()
                statusCached = status
                updateSchemaCached(status)
                if (it.data.option == ASCII_MODE && !suppressAsciiTips) {
                    showAsciiSwitchTips(status)
                    lastAsciiTipsText = asciiTipsText(status)
                }
            }

            is RimeMessage.DeployMessage -> {
                if (it.data == RimeMessage.DeployMessage.State.Start) {
                    OpenCCDictManager.buildOpenCCDict()
                }
            }

            is RimeMessage.CompositionMessage -> {
                val composition = it.data
                compositionCached = composition
            }

            is RimeMessage.PagedCandidatesMessage -> {
                val paged = it.data
                paging = paged.hasPrevPage
                hasMenu = paged.candidates.isNotEmpty()
            }

            is RimeMessage.BulkCandidatesMessage -> {
                paging = false
                hasMenu = it.data.candidates.isNotEmpty()
            }

            is RimeMessage.StatusMessage -> {
                statusCached = it.data
                updateSchemaCached(it.data)
            }

            else -> {}
        }
    }

    private fun updateSchemaCached(status: StatusProto) {
        val (schemaId, schemaName) = status
        // Engine response update won't send SchemaMessage, but usually update RimeStatus
        if (schemaId != schemaCached.schemaId) {
            runtimeOptionCache.clear()
            schemaCached = RimeSchema(schemaId)
            // notify downstream consumers that schema has changed
            messageFlow_.tryEmit(
                RimeMessage.SchemaMessage(
                    SchemaItem(schemaId, schemaName),
                ),
            )
        }
    }

    private fun showAsciiSwitchTips(status: StatusProto) {
        if (!showAsciiSwitchTips) return
        val tipsText = asciiTipsText(status)
        if (tipsText.isEmpty()) return

        lastAsciiTipsText = tipsText

        val tips = CompositionProto(tipsText)
        messageFlow_.tryEmit(RimeMessage.CompositionMessage(tips))
        compositionCached = tips
        asciiSwitchTipsJob?.cancel()
        asciiSwitchTipsJob = lifecycleScope.launch {
            delay(1000L)
            // composition must be read on the rime thread, never on Default;
            // bail out if sessions were dropped so we don't spawn an orphan session.
            runCatching {
                withRimeContext {
                    if (activeSession == null) return@withRimeContext
                    val composition = getRimeContext().composition
                    if (composition.length <= 0) {
                        handlePreedit(composition)
                    }
                }
            }
        }
    }

    /**
     * Start the native Rime dispatcher when storage is ready and the lifecycle is stopped.
     *
     * @return true when startup was accepted; false when storage is unavailable or the
     * lifecycle was not stopped.
     */
    fun startup(): Boolean {
        if (!UserDataManager.isStorageAvailable()) {
            Timber.w(
                "Skip starting rime: storage not available! (${UserDataManager.storageStateDescription()})",
            )
            return false
        }
        if (lifecycle.currentState != RimeLifecycle.State.STOPPED) {
            Timber.w("Skip starting rime: not at stopped state!")
            return false
        }
        registerRimeMessageHandler(::handleRimeMessage)
        lifecycleRegistry.emitEvent(RimeLifecycle.Event.ON_START)
        dispatcher.start()
        return true
    }

    fun finalize() {
        val state = lifecycle.currentState
        if (state != RimeLifecycle.State.READY && state != RimeLifecycle.State.STARTING) {
            Timber.w("Skip stopping rime: not at ready/starting state ($state)!")
            return
        }
        lifecycleRegistry.emitEvent(RimeLifecycle.Event.ON_STOP)
        Timber.i("Rime finalize()")
        dispatcher.stop().let {
            if (it.isNotEmpty()) {
                Timber.w("${it.size} job(s) didn't get a chance to run!")
            }
        }
        lifecycleRegistry.emitEvent(RimeLifecycle.Event.ON_STOPPED)
        unregisterRimeMessageHandler(::handleRimeMessage)
    }

    companion object {
        /** `SessionPool::kActivateCreated` */
        private const val SESSION_CREATED = 2

        private const val ASCII_MODE = "ascii_mode"

        /** Runtime option checked by librime's memory gear to skip learning. */
        private const val PRIVATE_MODE = "private_mode"

        private val messageFlow_ =
            MutableSharedFlow<RimeMessage<*>>(
                extraBufferCapacity = 256,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )

        private val rimeMessageHandlers = CopyOnWriteArrayList<(RimeMessage<*>) -> Unit>()

        init {
            System.loadLibrary("rime_jni")
        }

        // init
        @JvmStatic
        external fun startupRime(
            sharedDir: String,
            userDir: String,
            versionName: String,
            fullCheck: Boolean,
        ): Boolean

        @JvmStatic
        external fun joinRimeMaintenanceThread()

        @JvmStatic
        external fun exitRime()

        @JvmStatic
        external fun deployRimeSchemaFile(schemaFile: String): Boolean

        @JvmStatic
        external fun deployRimeConfigFile(
            fileName: String,
            versionKey: String,
        ): Boolean

        @JvmStatic
        external fun syncRimeUserData(): Boolean

        // session pool
        @JvmStatic
        external fun activateRimeSession(packageName: String?): Int

        @JvmStatic
        external fun rimeSessionCount(): Int

        // input
        @JvmStatic
        external fun processRimeKey(
            keycode: Int,
            mask: Int,
        ): Boolean

        @JvmStatic
        external fun commitRimeComposition(): Boolean

        @JvmStatic
        external fun clearRimeComposition()

        // output
        @JvmStatic
        external fun getRimeCommit(): CommitProto

        @JvmStatic
        external fun getRimeContext(): ContextProto

        @JvmStatic
        external fun getRimeStatus(): StatusProto

        // runtime options
        @JvmStatic
        external fun setRimeOption(
            option: String,
            value: Boolean,
        )

        @JvmStatic
        external fun getRimeOption(option: String): Boolean

        @JvmStatic
        external fun setRimeProperty(
            name: String,
            value: String,
        )

        @JvmStatic
        external fun getRimeSchemaList(): Array<SchemaItem>

        @JvmStatic
        external fun getCurrentRimeSchema(): String

        @JvmStatic
        external fun selectRimeSchema(schemaId: String): Boolean

        // testing
        @JvmStatic
        external fun simulateRimeKeySequence(keySequence: String): Boolean

        @JvmStatic
        external fun getRimeRawInput(): String

        @JvmStatic
        external fun getRimeCaretPos(): Int

        @JvmStatic
        external fun setRimeCaretPos(caretPos: Int)

        @JvmStatic
        external fun selectRimeCandidate(index: Int, global: Boolean): Boolean

        @JvmStatic
        external fun deleteRimeCandidate(index: Int, global: Boolean): Boolean

        @JvmStatic
        external fun changeRimeCandidatePage(backward: Boolean): Boolean

        @JvmStatic
        external fun getAvailableRimeSchemaList(): Array<SchemaItem>

        @JvmStatic
        external fun getSelectedRimeSchemaList(): Array<SchemaItem>

        @JvmStatic
        external fun selectRimeSchemas(schemaIds: Array<String>): Boolean

        @JvmStatic
        external fun getRimeCandidates(
            startIndex: Int,
            limit: Int,
        ): Array<CandidateProto>

        @JvmStatic
        external fun getRimeResponse(pagingMode: Boolean): RimeResponse

        @JvmStatic
        fun handleRimeMessage(
            type: Int,
            params: Array<Any>,
        ) {
            dispatchRimeMessage(RimeMessage.nativeCreate(type, params))
        }

        private fun dispatchRimeMessage(message: RimeMessage<*>) {
            for (handler in rimeMessageHandlers) {
                handler.invoke(message)
            }
            messageFlow_.tryEmit(message)
        }

        private fun registerRimeMessageHandler(handler: (RimeMessage<*>) -> Unit) {
            if (rimeMessageHandlers.contains(handler)) return
            rimeMessageHandlers.add(handler)
        }

        private fun unregisterRimeMessageHandler(handler: (RimeMessage<*>) -> Unit) {
            rimeMessageHandlers.remove(handler)
        }
    }
}
