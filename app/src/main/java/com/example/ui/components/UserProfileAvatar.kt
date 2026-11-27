package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.domain.model.AuthenticatedUser
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.VeltrixViolet

@Composable
fun UserProfileAvatar(
    user: AuthenticatedUser,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    val borderBrush = Brush.linearGradient(listOf(ElectricCyan, VeltrixViolet))

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .border(width = 1.5.dp, brush = borderBrush, shape = CircleShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        ElectricCyan.copy(alpha = 0.25f),
                        VeltrixViolet.copy(alpha = 0.35f)
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        if (!user.photoUrl.isNullOrBlank()) {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(user.photoUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = "Profile picture of ${user.displayName ?: user.email ?: "user"}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = { InitialsBadge(initials = user.initials) },
                error = { InitialsBadge(initials = user.initials) }
            )
        } else {
            InitialsBadge(initials = user.initials)
        }
    }
}

@Composable
private fun InitialsBadge(initials: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        MidnightNavy,
                        VeltrixViolet.copy(alpha = 0.55f)
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initials,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = ElectricCyan
        )
    }
}
