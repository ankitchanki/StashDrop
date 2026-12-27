package com.vibe.stashdrop.features.floatingdock

import android.app.*
import android.content.*
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.lifecycle.*
import androidx.savedstate.*
import com.vibe.stashdrop.MainActivity
import com.vibe.stashdrop.core.physics.IosSpringSpecs
import com.vibe.stashdrop.core.shaders.AuroraWave
import com.vibe.stashdrop.features.circletosearch.*
import com.vibe.stashdrop.features.clipboard.ShizukuClipboardMonitor
import com.vibe.stashdrop.features.stashshelf.*
import com.vibe.stashdrop.stashApp
import com.vibe.stashdrop.ui.theme.StashDropTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class OneUiThumbDockService: LifecycleService(), SavedStateRegistryOwner, ViewModelStoreOwner {
    companion object {
        val running=MutableStateFlow(false)
        val clipboardStatus=MutableStateFlow("Start the floating shelf to monitor the clipboard")
        const val STOP="stop"
        const val SEARCH="search"
    }
    private val saved=SavedStateRegistryController.create(this)
    override val savedStateRegistry get()=saved.savedStateRegistry
    override val viewModelStore=ViewModelStore()
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val density get()=resources.displayMetrics.density
    private val haptics by lazy { com.vibe.stashdrop.core.haptics.TactileHapticEngine(this) }
    /** Every overlay callback runs guarded: a failure is recorded and shown instead of closing the app. */
    private fun safely(where: String, block: ()->Unit) { runCatching(block).onFailure { report(where,it) } }
    private fun report(where: String, error: Throwable) {
        com.vibe.stashdrop.core.diagnostics.CrashReporter.record(this,error,"Floating bubble: $where")
        toast("$where failed: ${error.message ?: error.javaClass.simpleName}")
    }
    private val guard=CoroutineExceptionHandler { _,error -> report("Background task",error) }
    /** Compose animations need a frame clock; AndroidUiDispatcher supplies one tied to the Choreographer. */
    private val ui get()=androidx.compose.ui.platform.AndroidUiDispatcher.Main+guard
    private lateinit var dock: ComposeView
    private var dropTargets: View?=null
    private var sheet: View?=null
    private var sheetPinned by mutableStateOf(false)
    private var sheetBackAction: (()->Boolean)?=null
    private data class SheetDrag(val host: View,val flags: Int,val windowAlpha: Float,val viewAlpha: Float,
        var composerOpened: Boolean=false,var errorShown: Boolean=false)
    private var activeDrag: SheetDrag?=null
    private var dismiss: ComposeView?=null
    private var dismissShown by mutableStateOf(false)
    private var dismissHot by mutableStateOf(false)
    private var freeX=0f
    private var freeY=0f
    private lateinit var wave: ComposeView
    private lateinit var bar: BottomBarGestureOverlay
    private lateinit var clipboard: ShizukuClipboardMonitor
    private var settings by mutableStateOf(StashSettings())
    private var stash by mutableStateOf(emptyList<StashItemEntity>())
    private var absorbing by mutableStateOf(false)
    private val waveProgress=Animatable(0f)
    private var waveX by mutableFloatStateOf(0f)
    private var waveJob: Job?=null
    private var searchJob: Job?=null
    private var idleJob: Job?=null
    private var snapJob: Job?=null
    private var receiverRegistered=false
    private var shuttingDown=false
    private var screenSuspended=false
    private fun canShowOverlay(): Boolean = !shuttingDown && !screenSuspended &&
        Settings.canDrawOverlays(this) && getSystemService(PowerManager::class.java).isInteractive &&
        !getSystemService(KeyguardManager::class.java).isKeyguardLocked
    private val screenState=object: BroadcastReceiver() {
        override fun onReceive(context: Context,intent: Intent) = safely("Screen change") {
            if(intent.action==Intent.ACTION_SCREEN_OFF) {
                screenSuspended=true
                searchJob?.cancel(); waveJob?.cancel(); snapJob?.cancel()
                hideSheet(); idleJob?.cancel(); bar.close()
                absorbing=false
                dragged=Offset.Zero; dragFromLeft=null; lastDragTime=0L
                dismissShown=false; dismissHot=false; dismiss?.visibility=View.GONE
                dock.visibility=View.INVISIBLE; wave.visibility=View.GONE
            } else if(intent.action==Intent.ACTION_USER_PRESENT ||
                (intent.action==Intent.ACTION_SCREEN_ON && !getSystemService(KeyguardManager::class.java).isKeyguardLocked)) {
                screenSuspended=false
                dock.visibility=if(canShowOverlay()) View.VISIBLE else View.INVISIBLE
                wave.visibility=View.GONE; configureBar()
                if(canShowOverlay()) schedulePeek()
            }
        }
    }
    private var peeked=false
    private var left=false
    private var dragged=Offset.Zero
    private var dragFromLeft: Boolean?=null
    private var lastDragTime=0L
    private var snapVelocity=0f
    private lateinit var dockParams: WindowManager.LayoutParams
    private fun params(width: Int,height: Int,touchable: Boolean=true)=WindowManager.LayoutParams(width,height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            (if(touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),PixelFormat.TRANSLUCENT).apply {
            // Two visible decorative windows combine to 0.5775 opacity, below Android's 0.8 limit.
            alpha=if(touchable) 1f else .35f
            preferredRefreshRate=120f
        }
    private fun compose()=ComposeView(this).also { it.setViewTreeLifecycleOwner(this); it.setViewTreeSavedStateRegistryOwner(this); it.setViewTreeViewModelStoreOwner(this) }
    override fun onCreate() {
        saved.performAttach(); saved.performRestore(null); super.onCreate()
        val notifications=getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel("dock","Floating shelf",NotificationManager.IMPORTANCE_LOW))
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,1,Intent(this,javaClass).setAction(STOP),PendingIntent.FLAG_IMMUTABLE)
        // An activity target collapses the notification shade before the screenshot.
        val search=PendingIntent.getActivity(this,2,Intent(this,AssistActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val notification=NotificationCompat.Builder(this,"dock").setSmallIcon(android.R.drawable.ic_menu_save)
            .setContentTitle("StashDrop shelf is active").setContentText("Tap the edge handle for your shelf; hold for Google search")
            .setContentIntent(open).addAction(android.R.drawable.ic_menu_search,"Circle to Search",search)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel,"Stop",stop).setOngoing(true).build()
        val started=runCatching {
            androidx.core.app.ServiceCompat.startForeground(this,1,notification,
                if(Build.VERSION.SDK_INT>=34) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        }
        if(started.isFailure) { report("Starting the bubble",started.exceptionOrNull()!!); stopSelf(); return }
        if(!Settings.canDrawOverlays(this)) { stopSelf(); return }
        try {
            wave=compose().apply { setContent { AuroraWave(waveProgress.value,Offset(waveX,resources.displayMetrics.heightPixels.toFloat()),Modifier.fillMaxSize()) } }
            wave.visibility=View.GONE
            windows.addView(wave,params(-1,-1,false))
            dockParams=params((40*density).toInt(),(96*density).toInt()).apply {
                gravity=Gravity.TOP or Gravity.LEFT
                val position=getSharedPreferences("edge-position",MODE_PRIVATE)
                left=position.getBoolean("left",false)
                x=if(left) 0 else resources.displayMetrics.widthPixels-width
                y=(resources.displayMetrics.heightPixels*position.getFloat("height",.65f)).toInt()
                flags=flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            }
            dock=compose().apply {
                setContent { StashDropTheme(settings.accent) { ThumbDockIconComposable(stash.size,absorbing,{ safely("Opening the shelf") { haptics.tick(); showSheet() } },{ safely("Circle to Search",::launchSearch) },
                    { amount -> safely("Moving the bubble") { dragDock(amount) } },{ safely("Moving the handle",::endDockDrag) },edgeHandle=true,onDragCancel={cancelDockDrag()}) } }
                setOnDragListener { _,event ->
                    when(event.action) {
                        DragEvent.ACTION_DRAG_STARTED -> {
                            // The service cannot receive temporary URI drag grants; accept text only.
                            absorbing=false
                            activeDrag==null && event.clipDescription?.hasMimeType("text/*")==true
                        }
                        DragEvent.ACTION_DRAG_ENTERED -> {
                            if(!absorbing && settings.haptics) dock.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            absorbing=true; true
                        }
                        DragEvent.ACTION_DRAG_EXITED -> { absorbing=false; true }
                        DragEvent.ACTION_DROP -> {
                            absorbing=false
                            val clip=event.clipData
                            if(clip==null || clip.itemCount !in 1..30 ||
                                (0 until clip.itemCount).any { clip.getItemAt(it).uri != null || clip.getItemAt(it).text.isNullOrBlank() }) {
                                toast("Share files to StashDrop to grant access; overlay drops support up to 30 text items")
                                return@setOnDragListener false
                            }
                            val texts=(0 until clip.itemCount).map { clip.getItemAt(it).text.toString() }
                            lifecycleScope.launch(ui) {
                                var savedCount=0
                                try {
                                    texts.forEach { text -> stashApp.repository.addText(text); savedCount++ }
                                    // Feedback represents completed storage, not an attempted import.
                                    if(canShowOverlay() && settings.haptics) dock.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                } catch(e: CancellationException) { throw e }
                                catch(e: Exception) {
                                    toast(if(savedCount==0) "Could not save the drop. Share to StashDrop instead." else "Saved $savedCount of ${texts.size} items")
                                }
                            }; true
                        }
                        DragEvent.ACTION_DRAG_ENDED -> { absorbing=false; true }
                        else -> true
                    }
                }
            }
            // Added before the dock so the bubble stays above it.
            dismiss=compose().apply { setContent { DismissTarget(dismissShown,dismissHot) } }
            dismiss?.visibility=View.GONE
            windows.addView(dismiss,params(-1,(170*density).toInt(),false).apply { gravity=Gravity.BOTTOM })
            dock.visibility=if(canShowOverlay()) View.VISIBLE else View.INVISIBLE
            windows.addView(dock,dockParams)
            fun excludeBack(view: View) {
                view.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ ->
                    if(Build.VERSION.SDK_INT>=29) view.systemGestureExclusionRects=listOf(android.graphics.Rect(0,0,view.width,view.height))
                }
            }
            excludeBack(dock)
            bar=BottomBarGestureOverlay(this,windows,{p,x->
                waveX=x
                wave.visibility=if(p>0f) View.VISIBLE else View.GONE
                val velocity=waveProgress.velocity
                waveJob?.cancel()
                waveJob=lifecycleScope.launch(ui) { waveProgress.animateTo(p,IosSpringSpecs.follow(),initialVelocity=velocity) }
            },{ safely("Circle to Search",::launchSearch) })
            clipboard=ShizukuClipboardMonitor(this,stashApp.shizuku,stashApp.repository,lifecycleScope)
            lifecycleScope.launch(ui) { clipboard.status.collect { clipboardStatus.value=it } }
            lifecycleScope.launch(ui) { stashApp.repository.items.collect { stash=it } }
            lifecycleScope.launch(ui) { stashApp.preferences.settings.collect { value -> settings=value; configureBar(); if(value.autoStash) clipboard.start() else clipboard.stop() } }
            androidx.core.content.ContextCompat.registerReceiver(this,screenState,
                IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT) },
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered=true
            running.value=true; if(canShowOverlay()) schedulePeek()
        } catch(e: Exception) { toast(e.message ?: "Overlay unavailable"); stopSelf() }
    }
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        super.onStartCommand(intent,flags,startId)
        if(intent?.action==STOP) stopSelf()
        else if(intent?.action==SEARCH && ::dock.isInitialized) safely("Circle to Search",::launchSearch)
        return Service.START_NOT_STICKY
    }
    private fun configureBar() {
        if(shuttingDown || !::bar.isInitialized) return
        if(!Settings.canDrawOverlays(this)) { bar.close(); stopSelf(); return }
        if(settings.gesturesEnabled && canShowOverlay()) bar.attach(GestureSettings(swipe=true)) else bar.close()
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        hideSheet()
        absorbing=false
        dismissShown=false; dismissHot=false; dismiss?.visibility=View.GONE
        dragged=Offset.Zero; dragFromLeft=null; lastDragTime=0L
        configureBar()
        if(::dock.isInitialized && canShowOverlay()) endDockDrag()
    }
    private fun toast(text: String) { Toast.makeText(this,text,Toast.LENGTH_LONG).show() }
    private fun launchSearch() {
        if(!canShowOverlay() || searchJob?.isActive==true) return
        haptics.confirm(); hideSheet(); idleJob?.cancel()
        searchJob=lifecycleScope.launch(ui) {
            try {
                wave.visibility=View.VISIBLE
                val velocity=waveProgress.velocity
                waveJob?.cancel()
                waveJob=launch { waveProgress.animateTo(1f,IosSpringSpecs.follow(),initialVelocity=velocity) }
                waveJob?.cancel(); waveProgress.snapTo(0f)
                bar.close()
                dock.visibility=View.INVISIBLE; wave.visibility=View.INVISIBLE
                delay(80) // Let SurfaceFlinger remove our overlay before screenshot acquisition.
                val google=CircleToSearchOrchestrator(this@OneUiThumbDockService).launch()
                if(google) delay(900) // Keep the bubble out of Google's screenshot.
            } catch(e: CancellationException) { throw e
            } catch(e: Exception) { report("Circle to Search",e) }
            finally {
                // Search may be canceled while the screen turns off or the service is destroyed.
                // Never resurrect the floating handle (or gesture strip) on the lock screen.
                if(!shuttingDown) {
                    dock.visibility=if(canShowOverlay()) View.VISIBLE else View.INVISIBLE
                    wave.visibility=View.GONE; configureBar()
                    if(canShowOverlay()) schedulePeek()
                }
            }
        }
    }
    private fun dragDock(amount: Offset, fromLeft: Boolean=left) {
        idleJob?.cancel(); snapJob?.cancel(); peeked=false
        val now=SystemClock.uptimeMillis()
        if(lastDragTime>0) snapVelocity=(amount.x*1000f/(now-lastDragTime).coerceAtLeast(1)).coerceIn(-5000f,5000f)
        lastDragTime=now
        if(dragged==Offset.Zero) { dragFromLeft=fromLeft; haptics.reset(); freeX=dockParams.x.toFloat(); freeY=dockParams.y.toFloat(); dismissShown=true; dismiss?.visibility=View.VISIBLE }
        haptics.travel(amount.getDistance()/density)
        dragged+=amount; freeX+=amount.x; freeY+=amount.y
        // Magnet: near the dismiss target the bubble snaps onto it, like a chat head.
        val target=dismissCenter()
        val hot=target!=null && kotlin.math.hypot(freeX+dockParams.width/2-target.x,freeY+dockParams.height/2-target.y)<84*density
        if(hot!=dismissHot) { dismissHot=hot; if(hot) haptics.select() else haptics.tick() }
        if(hot && target!=null) { dockParams.x=(target.x-dockParams.width/2).toInt(); dockParams.y=(target.y-dockParams.height/2).toInt() }
        else { dockParams.x=freeX.toInt(); dockParams.y=freeY.toInt() }
        runCatching { windows.updateViewLayout(dock,dockParams) }.onFailure { stopSelf() }
    }
    /** Repositioning only: the dock snaps to the nearest edge and never launches anything on release. */
    private fun dismissCenter(): Offset? {
        val view=dismiss?.takeIf { it.isAttachedToWindow && it.height>0 } ?: return null
        val location=IntArray(2).also(view::getLocationOnScreen)
        return Offset(location[0]+view.width/2f,location[1]+view.height/2f)
    }
    private fun cancelDockDrag() { dismissHot=false; dragged=Offset.Zero; dragFromLeft=null; endDockDrag() }
    private fun endDockDrag() {
        dismissShown=false; dismiss?.visibility=View.GONE
        if(dismissHot) {
            dismissHot=false; haptics.confirm()
            toast("Bubble hidden · turn it on again in StashDrop")
            stopSelf(); return
        }
        val panelSide=dragFromLeft ?: left
        dragFromLeft=null
        val openedBySwipe = kotlin.math.abs(dragged.x)>48*density && kotlin.math.abs(dragged.x)>kotlin.math.abs(dragged.y)*1.4f
        val moved=dragged!=Offset.Zero
        dragged=Offset.Zero; lastDragTime=0L
        left=dockParams.x+ dockParams.width/2 < resources.displayMetrics.widthPixels/2
        val metrics=resources.displayMetrics
        val margin=(24*density).toInt()
        dockParams.y=dockParams.y.coerceIn(margin,maxOf(margin,metrics.heightPixels-dockParams.height-margin))
        springX(if(left) 0 else metrics.widthPixels-dockParams.width)
        getSharedPreferences("edge-position",MODE_PRIVATE).edit().putBoolean("left",left)
            .putFloat("height",dockParams.y.toFloat()/metrics.heightPixels).apply()
        if(moved) haptics.tick(.6f)
        if(openedBySwipe && left==panelSide) showSheet(panelSide) else schedulePeek()
    }
    private fun springX(target: Int) {
        val initialVelocity=snapVelocity
        snapJob?.cancel(); snapJob=lifecycleScope.launch(ui) {
            Animatable(dockParams.x.toFloat()).animateTo(target.toFloat(),IosSpringSpecs.follow(),initialVelocity=initialVelocity) {
                snapVelocity=velocity
                dockParams.x=value.toInt(); if(dock.isAttachedToWindow) windows.updateViewLayout(dock,dockParams)
            }
        }
    }
    private fun schedulePeek() {
        idleJob?.cancel(); idleJob=lifecycleScope.launch(ui) { delay(3000); if(sheet==null) {
            peeked=true
            // Narrow handle remains reachable on the selected edge.
            springX(if(left) 0 else resources.displayMetrics.widthPixels-dockParams.width)
        } }
    }
    private fun showSheet(fromLeft: Boolean=left) {
        if(!canShowOverlay()) return
        if(peeked) { peeked=false; springX(if(left) 0 else resources.displayMetrics.widthPixels-dockParams.width) }
        idleJob?.cancel(); if(sheet!=null) { hideSheet(); return }
        val root=compose()
        sheetPinned=false; sheetBackAction=null
        // A bounded panel consumes touches only inside itself; pinned mode does not take keyboard focus.
        val host=object: android.widget.FrameLayout(this) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                if(event.actionMasked==MotionEvent.ACTION_OUTSIDE) {
                    if(!sheetPinned && activeDrag==null) hideSheet()
                    return false
                }
                return super.onTouchEvent(event)
            }
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                // Pinned overlays do not own Android Back or keyboard focus. When unpinned,
                // dismiss the visible preview/dialog first before closing the whole shelf.
                if(event.keyCode==KeyEvent.KEYCODE_BACK && !sheetPinned) {
                    if(event.action==KeyEvent.ACTION_UP && sheetBackAction?.invoke()!=true) hideSheet()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        // Compose resolves its lifecycle from the window's root view.
        host.setViewTreeLifecycleOwner(this); host.setViewTreeSavedStateRegistryOwner(this); host.setViewTreeViewModelStoreOwner(this)
        host.addView(root)
        root.setContent { StashDropTheme(settings.accent) { IosFanOutStashSheet(stash,stashApp.repository,::hideSheet,{ safely("Circle to Search",::launchSearch) },
            {items,whatsapp->runCatching { VisualLensBridge.share(this,stashApp.repository,items,whatsapp); if(!sheetPinned) hideSheet() }.onFailure { toast(it.message.orEmpty()) }},
            {item->lifecycleScope.launch(ui) { stashApp.repository.delete(item) }},
            {view,items->safely("Dragging cards") { startGlobalDrag(host,view,items) }},compact=true,fromLeft=fromLeft,pinned=sheetPinned,onPinnedChange=::updateSheetPinned,
            onBackActionChanged={ action-> if(sheet===host) sheetBackAction=action }) } }
        val metrics=resources.displayMetrics
        val panelWidth=minOf((296*density).toInt(),(metrics.widthPixels*.78f).toInt())
        val panelHeight=minOf((420*density).toInt(),(metrics.heightPixels*.58f).toInt())
        val layout=params(panelWidth,panelHeight).apply {
            flags=(flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()) or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            gravity=Gravity.TOP or (if(fromLeft) Gravity.LEFT else Gravity.RIGHT)
            x=(12*density).toInt()
            y=(dockParams.y-panelHeight/3).coerceIn((48*density).toInt(),maxOf((48*density).toInt(),metrics.heightPixels-panelHeight-(32*density).toInt()))
        }
        sheet=host
        try { windows.addView(host,layout) } catch(e: Exception) {
            sheet=null; sheetBackAction=null; sheetPinned=false
            throw e
        }
    }
    private fun updateSheetPinned(pinned: Boolean) {
        val host=sheet ?: return
        if(activeDrag!=null || !canShowOverlay() || pinned==sheetPinned) return
        val layout=host.layoutParams as WindowManager.LayoutParams
        val previous=layout.flags
        layout.flags=if(pinned)
            (layout.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) and WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH.inv()
        else (layout.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()) or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        try {
            windows.updateViewLayout(host,layout); sheetPinned=pinned
        } catch(e: Exception) {
            layout.flags=previous
            report("Pinning the shelf",e)
        }
    }
    private fun startGlobalDrag(root: View,source: View,items: List<StashItemEntity>) {
        if(items.isEmpty() || activeDrag!=null || sheet!==root || !canShowOverlay()) return
        removeDropTargets()
        val panelLayout=root.layoutParams as WindowManager.LayoutParams
        val session=SheetDrag(root,panelLayout.flags,panelLayout.alpha,root.alpha)
        activeDrag=session
        // Either window may receive the terminal drag event. Finish only once and keep the
        // original composition mounted so rejected drops preserve selection, filter and preview.
        root.setOnDragListener { _,event ->
            when(event.action) {
                DragEvent.ACTION_DRAG_STARTED -> activeDrag===session
                DragEvent.ACTION_DRAG_ENDED -> { finishGlobalDrag(session,event.result); true }
                DragEvent.ACTION_DROP -> false // Never claim a drop that this invisible window didn't handle.
                else -> true
            }
        }
        val targets=runCatching {
            com.vibe.stashdrop.features.dragdrop.CompatibleDropTargets.create(this,stashApp.repository,items,
                { session.composerOpened=true },{ error-> session.errorShown=true; toast(error) },
                onTargetEntered={ if(settings.haptics) root.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) },
                onDragEnded={ accepted-> finishGlobalDrag(session,accepted) })
        }.getOrNull()
        if(targets!=null) {
            val metrics=resources.displayMetrics
            val layout=params(minOf((280*density).toInt(),metrics.widthPixels),(76*density).toInt()).apply {
                gravity=Gravity.TOP or Gravity.LEFT
                x=(dockParams.x-(120*density).toInt()).coerceIn(0,maxOf(0,metrics.widthPixels-width))
                y=(dockParams.y-(100*density).toInt()).coerceIn((48*density).toInt(),maxOf((48*density).toInt(),metrics.heightPixels-height))
            }
            // Suggested apps are a convenience, never a precondition for Android global drag.
            runCatching {
                windows.addView(targets,layout); dropTargets=targets
                if(android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    targets.alpha=0f; targets.scaleX=.96f; targets.scaleY=.96f
                    targets.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(140).start()
                }
            }
        }
        val started=runCatching {
            source.startDragAndDrop(stashApp.repository.clip(items),
                com.vibe.stashdrop.features.dragdrop.IosCardStackDragShadow(source,items,stashApp.repository),session,
                View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
        }.getOrDefault(false)
        if(activeDrag!==session) return
        if(started) {
            root.alpha=0f
            panelLayout.flags=panelLayout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            panelLayout.alpha=0f
            try { windows.updateViewLayout(root,panelLayout) }
            catch(e: Exception) {
                runCatching { source.cancelDragAndDrop() }
                finishGlobalDrag(session,false)
            }
        } else {
            session.errorShown=true
            finishGlobalDrag(session,false)
            toast("Drag could not start. Use Share instead.")
        }
    }
    private fun finishGlobalDrag(session: SheetDrag,accepted: Boolean) {
        if(activeDrag!==session) return
        activeDrag=null
        session.host.setOnDragListener(null)
        removeDropTargets()
        if(sheet!==session.host) return
        if(!canShowOverlay()) { hideSheet(); return }
        // Android's accepted bit is only a handoff. A target opening a composer is not delivery.
        if((accepted || session.composerOpened) && !sheetPinned) { hideSheet(); return }
        val layout=session.host.layoutParams as WindowManager.LayoutParams
        layout.flags=session.flags; layout.alpha=session.windowAlpha
        session.host.alpha=session.viewAlpha
        try { windows.updateViewLayout(session.host,layout) }
        catch(e: Exception) { hideSheet(); report("Restoring the shelf",e); return }
        if(!accepted && !session.composerOpened && !session.errorShown)
            toast("Drop was not accepted. Your items remain selected on the shelf.")
    }
    private fun removeDropTargets() {
        val targets=dropTargets
        dropTargets=null
        targets?.let { it.animate().cancel(); runCatching { windows.removeViewImmediate(it) } }
    }
    private fun hideSheet() {
        val host=sheet
        sheet=null; sheetPinned=false; sheetBackAction=null; activeDrag=null
        host?.setOnDragListener(null)
        removeDropTargets()
        host?.let { runCatching { windows.removeViewImmediate(it) } }
        if(canShowOverlay()) schedulePeek()
    }
    override fun onDestroy() {
        shuttingDown=true
        hideSheet()
        running.value=false
        clipboardStatus.value="Floating shelf is paused; clipboard monitoring is stopped"
        if(receiverRegistered) unregisterReceiver(screenState)
        if(::clipboard.isInitialized) clipboard.stop()
        if(::bar.isInitialized) bar.close()
        if(::dock.isInitialized) runCatching { windows.removeViewImmediate(dock) }
        if(::wave.isInitialized) runCatching { windows.removeViewImmediate(wave) }
        dismiss?.let { runCatching { windows.removeViewImmediate(it) } }
        viewModelStore.clear(); super.onDestroy()
    }
}
