package com.vibe.stashdrop.ui.shelf

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.text.format.Formatter
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vibe.stashdrop.features.stashshelf.*
import com.vibe.stashdrop.ui.theme.Origin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URI

private val webCandidate=Regex("https?://[^\\s<>]+",RegexOption.IGNORE_CASE)

/** Never resolve or fetch URLs during preview. Open is only offered for one unambiguous HTTP(S) URL. */
internal fun previewWebUrl(text: String?): String? {
    val candidates=webCandidate.findAll(text.orEmpty()).take(2).toList()
    if(candidates.size!=1) return null
    val raw=candidates.single().value
    // Match the sanitizer's surrounding-punctuation policy without quadratic scans.
    var end=raw.length
    var excessParens=raw.count { it==')' }-raw.count { it=='(' }
    var excessBrackets=raw.count { it==']' }-raw.count { it=='[' }
    while(end>0) {
        when {
            raw[end-1] in ".,!?;:" -> end--
            raw[end-1]==')' && excessParens>0 -> { end--; excessParens-- }
            raw[end-1]==']' && excessBrackets>0 -> { end--; excessBrackets-- }
            else -> break
        }
    }
    val candidate=raw.substring(0,end)
    val uri=runCatching { URI(candidate) }.getOrNull() ?: return null
    return candidate.takeIf {
        (uri.scheme.equals("http",true) || uri.scheme.equals("https",true)) &&
            !uri.host.isNullOrBlank() && uri.rawUserInfo==null
    }
}

/** A bounded local text view; Copy and Share still use the full saved text. */
internal fun previewText(text: String?): String = text.orEmpty().take(4000)

internal fun previewKind(item: StashItemEntity): String = when(item.category()) {
    ShelfCategory.URLS -> "Saved link"
    ShelfCategory.OTP -> "Saved code"
    ShelfCategory.IMAGES -> "Saved image"
    ShelfCategory.STICKERS -> "Saved sticker"
    ShelfCategory.VIDEOS -> "Saved video"
    ShelfCategory.FILES -> "Saved file"
    else -> "Saved note"
}

private fun startPreviewOpen(context: Context,repository: StashRepository,item: StashItemEntity,url: String?): Boolean =
    runCatching {
        val intent=if(item.fileName!=null) {
            // Recheck before granting just this attachment to the chosen viewer.
            require(repository.file(item)?.isFile==true)
            val uri=requireNotNull(repository.uri(item))
            Intent(Intent.ACTION_VIEW).setDataAndType(uri,item.mimeType).apply {
                clipData=ClipData.newRawUri("StashDrop file",uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else Intent(Intent.ACTION_VIEW,Uri.parse(requireNotNull(url)))
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

private fun copyPreviewText(context: Context,item: StashItemEntity): Boolean =
    runCatching {
        val manager=requireNotNull(context.getSystemService(ClipboardManager::class.java))
        val clip=ClipData.newPlainText("StashDrop",requireNotNull(item.text))
        // Prevent Android's clipboard overlay from displaying detected saved verification codes.
        if(item.category()==ShelfCategory.OTP && Build.VERSION.SDK_INT>=Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras=PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE,true) }
        }
        manager.setPrimaryClip(clip)
    }.isSuccess

@Composable
fun ShelfItemActions(modifier: Modifier=Modifier,onPreview: ()->Unit,onDelete: ()->Unit,onClose: ()->Unit) {
    Surface(modifier.clickable(interactionSource=null,indication=null) {},
        shape=RoundedCornerShape(22.dp),color=Color.White,shadowElevation=8.dp) {
        Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("Saved item",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                IconButton(onClick=onClose) { Icon(Icons.Outlined.Close,"Close item actions") }
            }
            TextButton(onClick=onPreview,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                Icon(Icons.Outlined.Visibility,null,Modifier.size(20.dp));Spacer(Modifier.width(12.dp))
                Text("Preview",Modifier.weight(1f))
            }
            TextButton(onClick=onDelete,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),
                colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.error)) {
                Icon(Icons.Outlined.DeleteOutline,null,Modifier.size(20.dp));Spacer(Modifier.width(12.dp))
                Text("Delete",Modifier.weight(1f))
            }
        }
    }
}

private data class PreviewFileInfo(val available: Boolean,val bytes: Long=0L)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShelfQuickPreview(item: StashItemEntity,repository: StashRepository,modifier: Modifier=Modifier,onClose: ()->Unit,onShare: ()->Unit) {
    val context=LocalContext.current
    val file=remember(item.id,item.fileName) { repository.file(item) }
    val fileInfo by produceState<PreviewFileInfo?>(null,item.id,file) {
        value=withContext(Dispatchers.IO) { PreviewFileInfo(file?.isFile==true,file?.length() ?: 0L) }
    }
    val url=remember(item.id,item.text) { previewWebUrl(item.text) }
    val shownText=remember(item.id,item.text) { previewText(item.text) }
    val host=remember(url) { runCatching { url?.let { URI(it).host } }.getOrNull() }
    val hasText=!item.text.isNullOrBlank()
    val hasFile=fileInfo?.available==true
    val canOpen=if(item.fileName!=null) hasFile else url!=null
    val canShare=if(item.fileName!=null) hasFile else hasText
    var notice by remember(item.id) { mutableStateOf<String?>(null) }
    Surface(modifier.clickable(interactionSource=null,indication=null) {},
        shape=RoundedCornerShape(22.dp),color=Color.White,shadowElevation=4.dp) {
        Column(Modifier.fillMaxSize().padding(12.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(previewKind(item),style=MaterialTheme.typography.titleMedium)
                    Text(item.collection.ifBlank { "Inbox" },style=MaterialTheme.typography.bodySmall,
                        color=Origin.Muted,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                IconButton(onClick=onClose) { Icon(Icons.Outlined.Close,"Close preview") }
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if(item.fileName!=null) {
                    if(fileInfo==null) Text("Checking local file…",style=MaterialTheme.typography.bodySmall,color=Origin.Muted)
                    else if(!hasFile) Text("Saved file is unavailable.",style=MaterialTheme.typography.bodyMedium,color=Origin.Muted)
                    else {
                        if(item.mimeType.startsWith("image/") || item.mimeType.startsWith("video/")) {
                            ShelfMediaThumbnail(item,file,Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(14.dp)))
                        }
                        Text(item.mimeType,style=MaterialTheme.typography.bodySmall,color=Origin.Muted)
                        Text(Formatter.formatShortFileSize(context,fileInfo?.bytes ?: 0L),style=MaterialTheme.typography.bodyMedium)
                    }
                }
                if(host!=null) {
                    Surface(shape=RoundedCornerShape(14.dp),color=Origin.Ground) {
                        Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Link,null,tint=MaterialTheme.colorScheme.primary,modifier=Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(host,style=MaterialTheme.typography.bodyMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
                if(hasText) Text(shownText,style=MaterialTheme.typography.bodyMedium)
                if(item.text.orEmpty().length>shownText.length)
                    Text("Preview shortened. Copy and Share keep the full saved text.",style=MaterialTheme.typography.bodySmall,color=Origin.Muted)
                if(!hasText && item.fileName==null)
                    Text("No saved text to preview.",style=MaterialTheme.typography.bodySmall,color=Origin.Muted)
                HorizontalDivider()
                // FlowRow wraps instead of squeezing controls offscreen at larger font sizes.
                FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    if(hasText) TextButton(modifier=Modifier.heightIn(min=48.dp),onClick={
                        notice=if(copyPreviewText(context,item)) "Copied to clipboard" else "Could not copy text"
                    }) { Icon(Icons.Outlined.ContentCopy,null,Modifier.size(19.dp));Spacer(Modifier.width(5.dp));Text("Copy") }
                    if(canOpen) TextButton(modifier=Modifier.heightIn(min=48.dp),onClick={
                        if(!startPreviewOpen(context,repository,item,url)) notice="No app could open this item."
                    }) { Icon(Icons.Outlined.OpenInNew,null,Modifier.size(19.dp));Spacer(Modifier.width(5.dp));Text("Open") }
                    if(canShare) TextButton(modifier=Modifier.heightIn(min=48.dp),onClick=onShare) {
                        Icon(Icons.Outlined.Share,null,Modifier.size(19.dp));Spacer(Modifier.width(5.dp));Text("Share")
                    }
                }
                notice?.let {
                    Text(it,style=MaterialTheme.typography.bodySmall,color=Origin.Muted)
                }
            }
        }
    }
}
