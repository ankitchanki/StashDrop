package com.vibe.stashdrop.features.floatingdock

import android.view.View
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vibe.stashdrop.core.physics.*
import com.vibe.stashdrop.features.stashshelf.*
import com.vibe.stashdrop.ui.shelf.*
import com.vibe.stashdrop.ui.theme.*

/** A long press on an unselected card moves that card, never unrelated selected content. */
internal fun shelfDragSelection(item: StashItemEntity,items: List<StashItemEntity>,selected: Set<String>): List<StashItemEntity> =
    if(item.id in selected) items.filter { it.id in selected }.ifEmpty { listOf(item) } else listOf(item)

@Composable
fun IosFanOutStashSheet(items: List<StashItemEntity>, repository: StashRepository, onDismiss: ()->Unit, onSearch: ()->Unit,
    onShare: (List<StashItemEntity>,Boolean)->Unit, onDelete: (StashItemEntity)->Unit,
    onGlobalDrag: (View,List<StashItemEntity>)->Unit, compact: Boolean=false, fromLeft: Boolean=false,
    pinned: Boolean=false, onPinnedChange: ((Boolean)->Unit)?=null,
    onBackActionChanged: ((()->Boolean)->Unit)?=null) {
    var filter by remember { mutableStateOf(ShelfCategory.ALL) }
    val visible=items.filter { filter.matches(it) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var deleting by remember { mutableStateOf<StashItemEntity?>(null) }
    var menuId by remember { mutableStateOf<String?>(null) }
    var previewId by remember { mutableStateOf<String?>(null) }
    val menuItem = items.firstOrNull { it.id == menuId }
    val previewItem = items.firstOrNull { it.id == previewId }
    val overlayOpen = menuItem != null || previewItem != null || deleting != null
    // The overlay host owns Android's Back dispatch. Only consume it when a local
    // item action is open; otherwise let the host close the whole shelf.
    SideEffect {
        onBackActionChanged?.invoke {
            when {
                deleting != null -> { deleting = null; true }
                previewId != null -> { previewId = null; true }
                menuId != null -> { menuId = null; true }
                else -> false
            }
        }
    }
    val currentItems by rememberUpdatedState(items)
    val currentSelected by rememberUpdatedState(selected)
    LaunchedEffect(items) {
        val ids=items.map { it.id }.toSet()
        selected=selected.intersect(ids)
        if (menuId !in ids) menuId=null
        if (previewId !in ids) previewId=null
        if (deleting?.id !in ids) deleting=null
    }
    val view=LocalView.current
    val context=androidx.compose.ui.platform.LocalContext.current
    val haptics=remember { com.vibe.stashdrop.core.haptics.TactileHapticEngine(context) }
    val inspection = androidx.compose.ui.platform.LocalInspectionMode.current
    // The compact panel blooms inward from the actual handle edge instead of sliding
    // upwards from nowhere. Use dp geometry and a draw-layer transform rather than layout.
    val reveal=remember(compact,fromLeft,inspection) { Animatable(if (inspection) 1f else 0f) }
    LaunchedEffect(reveal) { if (!inspection) reveal.animateTo(1f,IosSpringSpecs.reveal()) }
    Box(Modifier.fillMaxSize().then(if(compact) Modifier else Modifier.background(Color.Black.copy(alpha=.24f)).clickable(onClick=onDismiss)),contentAlignment=Alignment.BottomCenter) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(if(compact) 1f else .60f).graphicsLayer {
            val frame=shelfRevealFrame(reveal.value,compact,fromLeft)
            alpha=frame.alpha; scaleX=frame.scale; scaleY=frame.scale
            translationX=frame.translationXDp*density; translationY=frame.translationYDp*density
            transformOrigin=TransformOrigin(frame.pivotX,frame.pivotY)
        }.clickable(interactionSource=null,indication=null) {},
            shape=RoundedCornerShape(28.dp),color=Origin.Ground,shadowElevation=if(compact) 0.dp else 12.dp) {
            Column(Modifier.padding(horizontal=12.dp,vertical=8.dp)
                .then(if(overlayOpen) Modifier.clearAndSetSemantics {} else Modifier)) {
                Row(Modifier.fillMaxWidth().padding(vertical=2.dp),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(start=4.dp)) {
                        Text("Shelf",style=MaterialTheme.typography.titleLarge,color=Origin.Ink,maxLines=1)
                        if (onPinnedChange==null) Text("Hold a card to drag",fontSize=11.sp,color=Origin.Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                    onPinnedChange?.let { change ->
                        IconButton(onClick={change(!pinned)},
                            modifier=Modifier.semantics { stateDescription=if(pinned) "Pinned" else "Not pinned" },
                            colors=IconButtonDefaults.iconButtonColors(
                                containerColor=if(pinned) MaterialTheme.colorScheme.primaryContainer else Color.White,
                                contentColor=if(pinned) MaterialTheme.colorScheme.primary else Origin.Ink)) {
                            Icon(Icons.Outlined.PushPin,if(pinned) "Unpin shelf" else "Pin shelf",Modifier.size(20.dp))
                        }
                    }
                    IconButton(onClick=onSearch,colors=IconButtonDefaults.iconButtonColors(containerColor=MaterialTheme.colorScheme.primary,contentColor=Color.White)) {
                        Icon(Icons.Outlined.Search,"Circle to Search",Modifier.size(20.dp)) }
                    IconButton(onClick=onDismiss,colors=IconButtonDefaults.iconButtonColors(containerColor=Color.White,contentColor=Origin.Ink)) {
                        Icon(Icons.Outlined.Close,"Close shelf",Modifier.size(20.dp)) }
                }
                ShelfTypeFilters(filter) { filter=it; selected=emptySet() }
                if(visible.isEmpty()) Column(Modifier.weight(1f).fillMaxWidth(),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                    IconBadge(Icons.Outlined.Inventory2,MaterialTheme.colorScheme.primaryContainer,MaterialTheme.colorScheme.primary,size=48.dp,corner=16.dp)
                    Text("No ${filter.label.lowercase()} here",Modifier.padding(top=8.dp),style=MaterialTheme.typography.titleMedium,maxLines=1)
                    Text("Share to StashDrop from another app",color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall)
                }
                else LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    items(visible,key={item->item.id}) { item ->
                        val chosen=item.id in selected
                        SwipeDeleteItem(onDeleteRequest={deleting=item}) {
                        Card(modifier=Modifier.fillMaxWidth()
                            .pointerInput(item.id) { detectDragGesturesAfterLongPress(onDragStart={
                                haptics.confirm()
                                val picked=shelfDragSelection(item,currentItems,currentSelected)
                                onGlobalDrag(view,picked)
                            },onDrag={change,_->change.consume()}) },
                            onClick={ haptics.select(); selected=if(chosen) selected-item.id else selected+item.id },
                            shape=RoundedCornerShape(22.dp),colors=CardDefaults.cardColors(containerColor=Color.White),
                            border=if(chosen) BorderStroke(2.dp,MaterialTheme.colorScheme.primary) else null) {
                            if(item.mimeType.startsWith("image/") || item.mimeType.startsWith("video/")) {
                                Box(Modifier.fillMaxWidth().padding(6.dp)) {
                                    ShelfMediaThumbnail(item,repository.file(item),Modifier.fillMaxWidth().height(104.dp).clip(RoundedCornerShape(16.dp)))
                                    if(chosen) Icon(Icons.Outlined.CheckCircle,"Selected",Modifier.align(Alignment.TopStart).padding(6.dp),tint=MaterialTheme.colorScheme.primary)
                                    IconButton(onClick={menuId=item.id},modifier=Modifier.align(Alignment.BottomEnd),
                                        colors=IconButtonDefaults.iconButtonColors(containerColor=Color.White,contentColor=Origin.Ink)) {
                                        Icon(Icons.Outlined.MoreHoriz,"More item actions")
                                    }
                                }
                            } else Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically) {
                                ShelfMediaThumbnail(item,repository.file(item),Modifier.padding(end=10.dp).size(56.dp).clip(RoundedCornerShape(14.dp)))
                                Column(Modifier.weight(1f)) {
                                    item.text?.let { Text(it.replace('\n',' '),maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodyMedium) }
                                    if(item.text==null && !item.mimeType.startsWith("image/") && !item.mimeType.startsWith("video/"))
                                        Text(item.category().label,style=MaterialTheme.typography.bodySmall)
                                    if(item.collection.isNotBlank() && item.collection!="Inbox")
                                        Text(item.collection,color=Origin.Muted,style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                                }
                                if(chosen) Icon(Icons.Outlined.CheckCircle,"Selected",tint=MaterialTheme.colorScheme.primary)
                                IconButton(onClick={menuId=item.id}) { Icon(Icons.Outlined.MoreHoriz,"More item actions") }
                            }
                        }
                        }
                    }
                }
                if(selected.isNotEmpty()) Row(Modifier.padding(top=8.dp).fillMaxWidth().background(Origin.Ink,RoundedCornerShape(24.dp)).padding(end=10.dp),verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.width(118.dp).height(88.dp).pointerInput(selected) {
                        detectDragGesturesAfterLongPress(onDragStart={haptics.confirm(); onGlobalDrag(view,currentItems.filter {it.id in currentSelected})},onDrag={change,_->change.consume()})
                    },contentAlignment=Alignment.Center) {
                        val stack=items.filter {it.id in selected}.take(3)
                        stack.reversed().forEachIndexed { index,item ->
                            Surface(Modifier.width(92.dp).height(64.dp).graphicsLayer {
                                rotationZ=listOf(-4f,2f,5f)[index%3]; translationY=-index*5*density; shadowElevation=8*density
                            },shape=RoundedCornerShape(14.dp),color=Color.White) {
                                if(item.fileName!=null) ShelfMediaThumbnail(item,repository.file(item),Modifier.fillMaxSize())
                                else Text(item.text.orEmpty(),Modifier.padding(10.dp),maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelSmall)
                            }
                        }
                        Text("${selected.size}",Modifier.align(Alignment.TopEnd).padding(4.dp).background(MaterialTheme.colorScheme.primary,RoundedCornerShape(12.dp)).padding(horizontal=8.dp,vertical=3.dp),color=Color.White,fontSize=12.sp)
                    }
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Button(onClick={haptics.select(); onShare(items.filter { it.id in selected },true)}) { Text("WhatsApp",maxLines=1) }
                        Button(onClick={haptics.select(); onShare(items.filter { it.id in selected },false)},
                            colors=ButtonDefaults.buttonColors(containerColor=Color.White.copy(alpha=.14f),contentColor=Color.White)) { Text("Share",maxLines=1) }
                    }
                }
            }
        }
        menuItem?.let { item ->
            // Keep the menu inside the existing overlay window so no second window
            // can steal focus or touch input from the foreground app.
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(if(compact) 1f else .60f)
                .clip(RoundedCornerShape(28.dp)).background(Color.Black.copy(alpha=.12f))
                .clickable(interactionSource=null,indication=null) { menuId=null },
                contentAlignment=Alignment.BottomCenter) {
                ShelfItemActions(
                    modifier=Modifier.padding(8.dp).fillMaxWidth(),
                    onPreview={ menuId=null; previewId=item.id },
                    onDelete={ menuId=null; deleting=item },
                    onClose={ menuId=null }
                )
            }
        }
        previewItem?.let { item ->
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(if(compact) 1f else .60f)
                .clip(RoundedCornerShape(28.dp)).background(Origin.Ground)
                .clickable(interactionSource=null,indication=null) {},
                contentAlignment=Alignment.Center) {
                ShelfQuickPreview(item,repository,Modifier.fillMaxSize().padding(8.dp),
                    onClose={previewId=null},
                    onShare={onShare(listOf(item),false)})
            }
        }
        deleting?.let { item ->
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(if(compact) 1f else .60f)
                .clip(RoundedCornerShape(28.dp)).background(Color.Black.copy(alpha=.14f))
                .clickable(interactionSource=null,indication=null) { deleting=null })
            Surface(Modifier.align(Alignment.Center).padding(24.dp).fillMaxWidth().clickable(interactionSource=null,indication=null) {},
                shape=RoundedCornerShape(28.dp),color=Color.White,shadowElevation=16.dp) {
                Column(Modifier.padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                    Text("Delete saved item?",style=MaterialTheme.typography.titleLarge)
                    Text("This removes the item and its cached file permanently.",style=MaterialTheme.typography.bodyMedium)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.End) {
                        TextButton(onClick={deleting=null}) { Text("Keep item") }
                        TextButton(onClick={onDelete(item);deleting=null},colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error)) { Text("Delete permanently") }
                    }
                }
            }
        }
    }
}
