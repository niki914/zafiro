package com.niki914.zafiro.app.ui.chat.composable.attachment

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.niki914.uikit.infra.shape.G2CardShape
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.model.home.HomeChatFile
import com.niki914.zafiro.app.ui.model.home.HomeChatImage
import com.niki914.zafiro.app.ui.model.home.formatFileNameMiddleTruncated
import com.niki914.zafiro.app.ui.helper.PathBitmapState
import com.niki914.zafiro.app.ui.helper.rememberPathBitmapState
import com.niki914.zafiro.app.ui.viewer.LocalViewerOpener
import com.niki914.zafiro.app.ui.viewer.ViewerContent

@Composable
private fun BoxScope.CardRemoveOverlay(
    size: Dp,
    contentDescription: String,
    onRemove: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(size * 0.3f)
            .drawBehind {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent),
                    ),
                )
            },
    )
    Icon(
        imageVector = Icons.Default.Close,
        contentDescription = contentDescription,
        tint = Color.White,
        modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(horizontal = 6.dp, vertical = 6.dp)
            .size(16.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onRemove,
            ),
    )
}

@Composable
internal fun HomeChatImageCard(
    image: HomeChatImage,
    size: Dp,
    cornerRadius: Dp,
    onRemove: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val shape = G2CardShape(cornerRadius)
    val state = rememberPathBitmapState(image.path)
    val cardModifier = modifier
        .size(size)
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .then(
            if (onClick != null) {
                Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                )
            } else {
                Modifier
            }
        )

    Box(modifier = cardModifier) {
        when (state) {
            PathBitmapState.Loading -> Unit
            is PathBitmapState.Success -> {
                Image(
                    bitmap = state.bitmap,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            PathBitmapState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.BrokenImage,
                        contentDescription = "Broken Image Icon",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(if (size >= 100.dp) 32.dp else 20.dp),
                    )
                    if (size >= 100.dp) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.ui_image_unavailable),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        if (onRemove != null) {
            CardRemoveOverlay(
                size = size,
                contentDescription = "Remove Image Icon",
                onRemove = onRemove,
            )
        }
    }
}

@Composable
internal fun HomeChatFileCard(
    file: HomeChatFile,
    size: Dp,
    cornerRadius: Dp,
    onRemove: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val shape = G2CardShape(cornerRadius)
    val category = file.category
    val isCompact = size <= 80.dp

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (isCompact) {
            val displayName = formatFileNameMiddleTruncated(file.name, 11)
            Icon(
                imageVector = category.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 8.dp, top = 8.dp)
                    .size(20.dp),
            )
            Text(
                text = displayName,
                fontSize = 9.5.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Clip,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
            )
        } else {
            val displayName = formatFileNameMiddleTruncated(file.name, 32)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Icon(
                    imageVector = category.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp),
                )
                Column(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = displayName,
                        fontSize = 12.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(category.labelRes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        maxLines = 1,
                    )
                }
            }
        }

        if (onRemove != null) {
            CardRemoveOverlay(
                size = size,
                contentDescription = "Remove File Icon",
                onRemove = onRemove,
            )
        }
    }
}

@Composable
fun HomeChatAttachmentRow(
    images: List<HomeChatImage>,
    files: List<HomeChatFile>,
    cardSize: Dp,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    onRemoveImage: ((String) -> Unit)? = null,
    onRemoveFile: ((String) -> Unit)? = null,
) {
    val openViewer = LocalViewerOpener.current
    val allPaths = remember(images) { images.map { it.path } }

    Row(
        modifier = modifier
            // WHY: omit fillMaxWidth so callers can right-align the row to its content width.
            .clip(G2CardShape(cornerRadius))
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        images.forEachIndexed { index, image ->
            HomeChatImageCard(
                image = image,
                size = cardSize,
                cornerRadius = cornerRadius,
                onRemove = onRemoveImage?.let { remove -> { remove(image.id) } },
                onClick = {
                    openViewer(ViewerContent.Image.of(allPaths, index))
                },
            )
        }
        files.forEach { file ->
            HomeChatFileCard(
                file = file,
                size = cardSize,
                cornerRadius = cornerRadius,
                onRemove = onRemoveFile?.let { remove -> { remove(file.id) } },
            )
        }
    }
}
