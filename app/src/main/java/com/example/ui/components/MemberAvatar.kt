package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.PhotoEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MemberAvatar(
    name: String,
    photoDataUrl: String,
    size: Dp,
    modifier: Modifier = Modifier,
    borderWidth: Dp = 3.dp,
    borderColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val isDataUrl = photoDataUrl.startsWith("data:image/")
    val isHttpUrl = photoDataUrl.startsWith("http://") || photoDataUrl.startsWith("https://")

    val decodedBitmap by produceState<Bitmap?>(initialValue = null, key1 = photoDataUrl) {
        value = if (isDataUrl) {
            withContext(Dispatchers.Default) {
                PhotoEncoder.decodeDataUrlToBitmap(photoDataUrl)
            }
        } else {
            null
        }
    }

    val contentDesc = stringResource(R.string.cd_member_avatar, name.ifBlank { "Member" })

    Surface(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .border(BorderStroke(borderWidth, borderColor), CircleShape),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        when {
            decodedBitmap != null -> {
                Image(
                    bitmap = decodedBitmap!!.asImageBitmap(),
                    contentDescription = contentDesc,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            isHttpUrl -> {
                AsyncImage(
                    model = photoDataUrl,
                    contentDescription = contentDesc,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                MonogramFallback(name = name, size = size)
            }
        }
    }
}

@Composable
private fun MonogramFallback(name: String, size: Dp) {
    val initials = name.trim()
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .take(2)
        .joinToString("") { it.first().uppercaseChar().toString() }
        .ifEmpty { "?" }

    val primary = MaterialTheme.colorScheme.primary
    val container = MaterialTheme.colorScheme.surfaceContainerHigh
    val surface = MaterialTheme.colorScheme.surfaceContainer

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(surface, container)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initials,
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = (size.value * 0.34f).sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            ),
            color = primary.copy(alpha = 0.88f)
        )
    }
}
