package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.MidnightNavy
import com.example.ui.theme.VeltrixViolet

/**
 * Original VELTRIX Geometric V Monogram with subtle neural-network connected nodes.
 * Uses Electric Cyan (#00D9FF) and Violet (#825BFF) accents.
 */
@Composable
fun VeltrixGeometricLogo(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    showOuterHalo: Boolean = true
) {
    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val center = Offset(w / 2f, h / 2f)

            if (showOuterHalo) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ElectricCyan.copy(alpha = 0.22f),
                            VeltrixViolet.copy(alpha = 0.10f),
                            MidnightNavy.copy(alpha = 0f)
                        ),
                        center = center,
                        radius = w * 0.55f
                    ),
                    radius = w * 0.55f,
                    center = center
                )
            }

            // Outer hexagonal tech shield frame
            val hexPath = Path().apply {
                moveTo(w * 0.50f, h * 0.06f)
                lineTo(w * 0.90f, h * 0.26f)
                lineTo(w * 0.90f, h * 0.74f)
                lineTo(w * 0.50f, h * 0.94f)
                lineTo(w * 0.10f, h * 0.74f)
                lineTo(w * 0.10f, h * 0.26f)
                close()
            }
            drawPath(
                path = hexPath,
                brush = Brush.linearGradient(
                    colors = listOf(
                        ElectricCyan.copy(alpha = 0.45f),
                        VeltrixViolet.copy(alpha = 0.45f)
                    )
                ),
                style = Stroke(width = w * 0.032f, join = StrokeJoin.Round)
            )

            // Key vertices for the geometric V monogram
            val leftOuterTop = Offset(w * 0.22f, h * 0.26f)
            val leftInnerTop = Offset(w * 0.36f, h * 0.26f)
            val leftMidFacet = Offset(w * 0.37f, h * 0.56f)
            val bottomApex = Offset(w * 0.50f, h * 0.82f)
            val innerCenterApex = Offset(w * 0.50f, h * 0.58f)
            val rightMidFacet = Offset(w * 0.63f, h * 0.56f)
            val rightInnerTop = Offset(w * 0.64f, h * 0.26f)
            val rightOuterTop = Offset(w * 0.78f, h * 0.26f)

            // Left Wing Facet (Electric Cyan -> Violet)
            val leftWingPath = Path().apply {
                moveTo(leftOuterTop.x, leftOuterTop.y)
                lineTo(leftInnerTop.x, leftInnerTop.y)
                lineTo(innerCenterApex.x, innerCenterApex.y)
                lineTo(bottomApex.x, bottomApex.y)
                close()
            }
            drawPath(
                path = leftWingPath,
                brush = Brush.linearGradient(
                    colors = listOf(ElectricCyan, VeltrixViolet),
                    start = leftOuterTop,
                    end = bottomApex
                )
            )

            // Right Wing Facet (Electric Cyan -> Deep Violet)
            val rightWingPath = Path().apply {
                moveTo(rightOuterTop.x, rightOuterTop.y)
                lineTo(rightInnerTop.x, rightInnerTop.y)
                lineTo(innerCenterApex.x, innerCenterApex.y)
                lineTo(bottomApex.x, bottomApex.y)
                close()
            }
            drawPath(
                path = rightWingPath,
                brush = Brush.linearGradient(
                    colors = listOf(ElectricCyan.copy(alpha = 0.85f), VeltrixViolet),
                    start = rightOuterTop,
                    end = bottomApex
                )
            )

            // Precision neural network edge lines across facets
            val strokeWidth = (w * 0.028f).coerceAtLeast(1.5f)
            drawLine(
                color = MidnightNavy.copy(alpha = 0.65f),
                start = leftInnerTop,
                end = leftMidFacet,
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round
            )
            drawLine(
                color = MidnightNavy.copy(alpha = 0.65f),
                start = rightInnerTop,
                end = rightMidFacet,
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round
            )
            drawLine(
                color = ElectricCyan.copy(alpha = 0.9f),
                start = leftMidFacet,
                end = rightMidFacet,
                strokeWidth = strokeWidth * 0.85f,
                cap = StrokeCap.Round
            )

            // Connected Neural Nodes at structural vertices
            val nodeRadius = (w * 0.042f).coerceAtLeast(2.2f)
            val nodes = listOf(
                leftOuterTop to ElectricCyan,
                rightOuterTop to ElectricCyan,
                leftMidFacet to ElectricCyan,
                rightMidFacet to ElectricCyan,
                innerCenterApex to VeltrixViolet,
                bottomApex to ElectricCyan
            )
            nodes.forEach { (point, color) ->
                drawCircle(
                    color = MidnightNavy,
                    radius = nodeRadius * 1.35f,
                    center = point
                )
                drawCircle(
                    color = color,
                    radius = nodeRadius,
                    center = point
                )
            }
        }
    }
}

@Composable
fun VeltrixBrandHeaderLockup(
    modifier: Modifier = Modifier,
    logoSize: Dp = 40.dp,
    showTagline: Boolean = true
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        VeltrixGeometricLogo(size = logoSize)
        Column {
            Text(
                text = "VELTRIX",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.5.sp
                ),
                color = MaterialTheme.colorScheme.onBackground
            )
            if (showTagline) {
                Text(
                    text = "Intelligence. In Motion.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
