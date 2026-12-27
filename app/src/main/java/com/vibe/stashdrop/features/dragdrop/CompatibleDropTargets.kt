package com.vibe.stashdrop.features.dragdrop

import android.content.*
import android.content.pm.PackageManager
import android.view.*
import android.widget.*
import com.vibe.stashdrop.features.circletosearch.VisualLensBridge
import com.vibe.stashdrop.features.stashshelf.*

/** Only activities advertising support for this exact share intent. No usage-history permission. */
object CompatibleDropTargets {
    fun create(context: Context, repository: StashRepository, items: List<StashItemEntity>,
        onComplete: () -> Unit, onError: (String) -> Unit,
        onTargetEntered: () -> Unit = {}, onDragEnded: (Boolean) -> Unit = {}): View? {
        val intent=VisualLensBridge.intent(repository,items)
        val manager=context.packageManager
        val history=context.getSharedPreferences("share-targets",Context.MODE_PRIVATE)
        val matches=manager.queryIntentActivities(intent,PackageManager.MATCH_DEFAULT_ONLY)
            .filter { it.activityInfo.packageName!=context.packageName && it.activityInfo.exported &&
                (it.activityInfo.permission==null || context.checkSelfPermission(it.activityInfo.permission)==PackageManager.PERMISSION_GRANTED) }
            .distinctBy { it.activityInfo.packageName }
            .sortedWith(compareByDescending<android.content.pm.ResolveInfo> { history.getLong(it.activityInfo.packageName,0L) }
                .thenBy { if(it.activityInfo.packageName in listOf("com.whatsapp","org.telegram.messenger")) 0 else 1 }
                .thenBy { it.loadLabel(manager).toString() }).take(4)
        if(matches.isEmpty()) return null
        val density=context.resources.displayMetrics.density
        val row=LinearLayout(context).apply {
            orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER
            background=android.graphics.drawable.GradientDrawable().apply { setColor(0xFF20283A.toInt()); cornerRadius=20*density }
            setPadding((8*density).toInt(),(6*density).toInt(),(8*density).toInt(),(6*density).toInt())
            elevation=10*density
        }
        var active: Int?=null
        var opened=false
        var dragRunning=false
        val opens=mutableListOf<()->Boolean>()
        fun targetBackground(hot: Boolean)=android.graphics.drawable.GradientDrawable().apply {
            cornerRadius=14*density
            setColor(if(hot) 0xFF414D69.toInt() else android.graphics.Color.TRANSPARENT)
            if(hot) setStroke((1*density).toInt().coerceAtLeast(1),0xFFB4C9FF.toInt())
        }
        fun highlight(next: Int?,x: Float=0f,y: Float=0f) {
            if(active!=next) {
                active?.let { index ->
                    row.getChildAt(index).apply {
                        animate().cancel()
                        background=targetBackground(false)
                        animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f).setDuration(100).start()
                    }
                }
                active=next
                next?.let { index ->
                    row.getChildAt(index).apply {
                        animate().cancel()
                        background=targetBackground(true)
                        animate().scaleX(1.045f).scaleY(1.045f).setDuration(100).start()
                    }
                    onTargetEntered()
                }
            }
            next?.let { index -> row.getChildAt(index).apply {
                // Move only the target's visual by a few dp toward the actual finger.
                // Android retains ownership of the external drag shadow and drop dispatch.
                if(android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    translationX=targetAttraction(x-(left+right)/2f,density)
                    translationY=targetAttraction(y-(top+bottom)/2f,density)
                }
            } }
        }
        fun resolveAt(x: Float,y: Float): Int? {
            if(x<0f || y<0f || x>row.width || y>row.height || !dragRunning) return null
            val bounds=(0 until row.childCount).map { row.getChildAt(it).let { view ->
                DropBounds(view.left.toFloat(),view.top.toFloat(),view.right.toFloat(),view.bottom.toFloat())
            } }
            return magneticTarget(bounds,x,y,active,5*density)
        }
        matches.forEach { match ->
            val column=LinearLayout(context).apply {
                orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER
                background=targetBackground(false)
                contentDescription="Open share in ${match.loadLabel(manager)}"
            }
            val icon=ImageView(context).apply { setImageDrawable(match.loadIcon(manager)); contentDescription="Share to ${match.loadLabel(manager)}" }
            column.addView(icon,LinearLayout.LayoutParams((36*density).toInt(),(36*density).toInt()))
            column.addView(TextView(context).apply { text=match.loadLabel(manager); textSize=10f; setTextColor(android.graphics.Color.WHITE); maxLines=1; gravity=Gravity.CENTER; ellipsize=android.text.TextUtils.TruncateAt.END })
            fun send(): Boolean {
                if(opened) return false
                val result=runCatching {
                    // An explicit drop only opens the receiver's composer. It never sends a message.
                    context.startActivity(Intent(intent).setComponent(ComponentName(match.activityInfo.packageName,match.activityInfo.name)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                if(result.isFailure) {
                    onError("This app could not open the shared item. Try another app.")
                    return false
                }
                opened=true
                runCatching { history.edit().putLong(match.activityInfo.packageName,System.currentTimeMillis()).apply() }
                onComplete()
                return true
            }
            opens.add { send() }
            column.setOnClickListener { send() }
            row.addView(column,LinearLayout.LayoutParams(0,(62*density).toInt(),1f))
        }
        // The strip owns hit testing so the visual selection and actual target cannot disagree.
        // It returns false for a release in blank space; only a compatible highlighted app opens.
        row.setOnDragListener { _,event ->
            when(event.action) {
                DragEvent.ACTION_DRAG_STARTED -> { dragRunning=true; opened=false; true }
                DragEvent.ACTION_DRAG_ENTERED -> true
                DragEvent.ACTION_DRAG_LOCATION -> { highlight(resolveAt(event.x,event.y),event.x,event.y); true }
                DragEvent.ACTION_DRAG_EXITED -> { highlight(null); true }
                DragEvent.ACTION_DROP -> {
                    val selected=resolveAt(event.x,event.y)
                    highlight(selected,event.x,event.y)
                    selected?.let { opens[it]() } ?: false
                }
                DragEvent.ACTION_DRAG_ENDED -> { dragRunning=false; highlight(null); onDragEnded(event.result); true }
                else -> false
            }
        }
        return row
    }
}
