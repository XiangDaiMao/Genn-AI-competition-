package com.luma.local.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Small portraits use vector lighting, avoiding an offscreen filter for every list row. */
@Composable
internal fun Modifier.avatarGlass(): Modifier = drawWithCache {
    val center = Offset(size.width/2f,size.height/2f)
    val radius = size.minDimension / 2f
    val inset = 0.8.dp.toPx()
    val rim = Brush.sweepGradient(listOf(Color(0xBFFFFFFF),Color(0x55BAE6FF),
        Color(0x22FFFFFF),Color(0x55F6D4B5),Color(0xBFFFFFFF)),center)
    val shine = Brush.radialGradient(listOf(Color.White.copy(alpha=0.28f),Color.Transparent),
        center+Offset(-radius*0.35f,-radius*0.52f),radius*1.25f)
    onDrawWithContent {
        drawContent()
        drawCircle(shine,radius-inset)
        drawCircle(rim,radius-inset,style=Stroke(1.1.dp.toPx()))
    }
}

