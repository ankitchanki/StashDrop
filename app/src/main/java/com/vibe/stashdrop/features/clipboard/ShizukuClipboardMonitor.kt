package com.vibe.stashdrop.features.clipboard

import android.content.*
import com.vibe.stashdrop.core.shizuku.*
import com.vibe.stashdrop.features.stashshelf.StashRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Disabled by default: clipboard content may contain passwords or one-time codes. */
class ShizukuClipboardMonitor(context: Context, private val manager: ShizukuConnectionManager, private val repository: StashRepository,
    private val scope: CoroutineScope) {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    @Volatile private var enabled = false
    private val mutable = MutableStateFlow("Auto-stash is off")
    val status = mutable.asStateFlow()
    private val local = ClipboardManager.OnPrimaryClipChangedListener {
        runCatching { ClipboardPrivacy.autoStashText(clipboard.primaryClip) }.getOrNull()?.let(::receive)
    }
    private val remote = object : IClipboardCallback.Stub() { override fun onChanged(text: String?) { text?.let(::receive) } }
    @Synchronized private fun receive(text: String) {
        if (!enabled || text.isBlank()) return
        scope.launch {
            if (!enabled) return@launch
            try { repository.addText(text, true) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (enabled) mutable.value = "Could not save copied text; check storage" }
        }
    }
    private var remoteService: IPrivilegedService? = null
    private var connectionJob: Job? = null
    fun start() {
        if (enabled) return
        enabled = true; clipboard.addPrimaryClipChangedListener(local)
        connectionJob = scope.launch {
            manager.state.collectLatest { state ->
                withContext(Dispatchers.IO) {
                    runCatching { remoteService?.stopClipboard() }; remoteService = null
                    if (state.connected) runCatching {
                        val service = checkNotNull(manager.service); service.startClipboard(remote); remoteService = service
                        mutable.value = "Background auto-stash · marked clips skipped"
                    }.onFailure { mutable.value = "Background listener unavailable; foreground only" }
                    else mutable.value = "Foreground only · marked clips skipped"
                }
            }
        }
    }
    fun stop() {
        enabled = false; connectionJob?.cancel(); connectionJob = null
        clipboard.removePrimaryClipChangedListener(local)
        val service = remoteService; remoteService = null
        // Cleanup must outlive the LifecycleService's canceled scope.
        if(service != null) Thread { runCatching { service.stopClipboard() } }.start()
        mutable.value = "Auto-stash is off"
    }
}
