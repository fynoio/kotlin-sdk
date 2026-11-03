package io.fyno.inapp.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import io.fyno.inapp.model.Attachment
import io.fyno.inapp.model.AttachmentType
import io.fyno.inapp.model.InAppMessage
import io.fyno.inapp.model.MessageButton
import io.fyno.inapp.model.QuickReply

private val ThumbSize = 132.dp

/** Attachment thumbnails. Tapping one opens the in-app viewer. */
@Composable
fun FynoAttachments(
    attachments: List<Attachment>,
    modifier: Modifier = Modifier,
    onAttachmentClick: (Attachment) -> Unit = {},
) {
    if (attachments.isEmpty()) return
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        attachments.forEach { a ->
            when (a.type) {
                AttachmentType.IMAGE -> ImageThumb(a, onAttachmentClick)
                else -> FileThumb(a, onAttachmentClick)
            }
        }
    }
}

@Composable
private fun ImageThumb(a: Attachment, onClick: (Attachment) -> Unit) {
    val painter = rememberAsyncImagePainter(a.url)
    Box(
        Modifier
            .size(ThumbSize)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onClick(a) },
        contentAlignment = Alignment.Center,
    ) {
        when (painter.state) {
            is AsyncImagePainter.State.Loading ->
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            is AsyncImagePainter.State.Error -> BrokenMedia(a)
            else -> Image(
                painter = painter,
                contentDescription = a.name ?: "Image attachment",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun BrokenMedia(a: Attachment) {
    Column(
        Modifier.padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            Icons.Filled.InsertDriveFile, null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Unavailable",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun FileThumb(a: Attachment, onClick: (Attachment) -> Unit) {
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onClick(a) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            when (a.type) {
                AttachmentType.VIDEO -> Icons.Filled.PlayArrow
                AttachmentType.AUDIO -> Icons.Filled.MusicNote
                AttachmentType.FILE -> Icons.Filled.Description
                else -> Icons.Filled.InsertDriveFile
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Column {
            Text(
                a.name ?: a.type.name.lowercase().replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
            Text(
                "Tap to open",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Template buttons. One primary, the rest subordinate. */
@Composable
fun FynoMessageButtons(
    buttons: List<MessageButton>,
    modifier: Modifier = Modifier,
    onClick: (MessageButton) -> Unit,
) {
    if (buttons.isEmpty()) return
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        buttons.forEachIndexed { i, b ->
            if (i == 0) {
                Button(
                    onClick = { onClick(b) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(b.label, maxLines = 1) }
            } else {
                OutlinedButton(
                    onClick = { onClick(b) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(b.label, maxLines = 1) }
            }
        }
    }
}

/** Quick replies as chips. */
@Composable
fun FynoQuickReplies(
    replies: List<QuickReply>,
    modifier: Modifier = Modifier,
    onSelect: (QuickReply) -> Unit,
) {
    if (replies.isEmpty()) return
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        replies.forEach { r ->
            SuggestionChip(
                onClick = { onSelect(r) },
                label = { Text(r.label, maxLines = 1) },
                modifier = Modifier.heightIn(min = 40.dp),
            )
        }
    }
}

/** All rich content for one message. */
@Composable
fun FynoRichContent(
    message: InAppMessage,
    modifier: Modifier = Modifier,
    onButtonClick: (InAppMessage, MessageButton) -> Unit = { _, _ -> },
    onQuickReply: (InAppMessage, QuickReply) -> Unit = { _, _ -> },
    onAttachmentClick: (InAppMessage, Attachment) -> Unit = { _, _ -> },
) {
    val c = message.notificationContent
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FynoAttachments(c.attachments) { onAttachmentClick(message, it) }
        FynoMessageButtons(c.buttons) { onButtonClick(message, it) }
        FynoQuickReplies(c.quickReplies) { onQuickReply(message, it) }
    }
}
