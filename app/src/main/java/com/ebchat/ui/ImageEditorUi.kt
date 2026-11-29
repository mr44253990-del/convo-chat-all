package com.ebchat.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Pre-send image editor, v7.0.0: Crop (centre square), Rotate, Draw, Text and
 * Blur-face (blurred rectangle). The original [Bitmap] is never mutated —
 * every edit is kept as state and only applied to a fresh copy by
 * [applyImageEdits] when the user taps Send, so Cancel always keeps the
 * original untouched.
 */

// All overlay coordinates are relative (0f..1f) so they survive rotation/crop.

data class DrawStroke(val points: List<Offset>, val color: Color = Color.Red)
data class TextOverlay(val text: String, val x: Float, val y: Float)
data class BlurRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

data class ImageEditState(
    val rotationDegrees: Int = 0,
    val cropSquare: Boolean = false,
    val strokes: List<DrawStroke> = emptyList(),
    val texts: List<TextOverlay> = emptyList(),
    val blurRects: List<BlurRect> = emptyList()
) {
    fun isEmpty(): Boolean =
        rotationDegrees == 0 && !cropSquare && strokes.isEmpty() && texts.isEmpty() && blurRects.isEmpty()
}

private enum class EditTool { NONE, DRAW, TEXT, BLUR }

/** Loads a bitmap from a content/file Uri, or null when it cannot be decoded. */
fun loadBitmapForEditing(context: Context, uri: Uri): Bitmap? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
}.getOrNull()

/**
 * Applies [state] to a NEW bitmap (the input is never mutated):
 * rotate -> centre-square crop -> draw strokes -> draw text -> blur each
 * blur-rect by downscaling the region and scaling it back up (real pixel
 * blur, not just a grey box). Returns the original bitmap when nothing was
 * edited.
 */
fun applyImageEdits(source: Bitmap, state: ImageEditState): Bitmap {
    if (state.isEmpty()) return source
    var bitmap = source
    if (state.rotationDegrees != 0) {
        val matrix = Matrix().apply { postRotate(state.rotationDegrees.toFloat()) }
        bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
    if (state.cropSquare) {
        val side = minOf(bitmap.width, bitmap.height)
        val x = (bitmap.width - side) / 2
        val y = (bitmap.height - side) / 2
        bitmap = Bitmap.createBitmap(bitmap, x, y, side, side)
    }
    if (state.strokes.isEmpty() && state.texts.isEmpty() && state.blurRects.isEmpty()) return bitmap
    val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(out)
    val w = out.width.toFloat()
    val h = out.height.toFloat()
    // Blur rects first so strokes/text drawn over them stay sharp.
    for (rect in state.blurRects) {
        val left = (rect.left.coerceIn(0f, 1f) * w).toInt().coerceIn(0, out.width - 1)
        val top = (rect.top.coerceIn(0f, 1f) * h).toInt().coerceIn(0, out.height - 1)
        val right = (rect.right.coerceIn(0f, 1f) * w).toInt().coerceIn(left + 1, out.width)
        val bottom = (rect.bottom.coerceIn(0f, 1f) * h).toInt().coerceIn(top + 1, out.height)
        val regionW = right - left
        val regionH = bottom - top
        if (regionW < 4 || regionH < 4) continue
        val region = Bitmap.createBitmap(out, left, top, regionW, regionH)
        val small = Bitmap.createScaledBitmap(region, (regionW / 12).coerceAtLeast(1), (regionH / 12).coerceAtLeast(1), true)
        val blurred = Bitmap.createScaledBitmap(small, regionW, regionH, true)
        canvas.drawBitmap(blurred, left.toFloat(), top.toFloat(), null)
        region.recycle()
        small.recycle()
        blurred.recycle()
    }
    for (stroke in state.strokes) {
        if (stroke.points.size < 2) continue
        val path = android.graphics.Path()
        val paint = Paint().apply {
            color = stroke.color.toArgb()
            strokeWidth = (w * 0.012f).coerceAtLeast(4f)
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            isAntiAlias = true
        }
        stroke.points.forEachIndexed { i, p ->
            val x = p.x.coerceIn(0f, 1f) * w
            val y = p.y.coerceIn(0f, 1f) * h
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, paint)
    }
    for (overlay in state.texts) {
        val paint = Paint().apply {
            color = android.graphics.Color.WHITE
            textSize = (w * 0.06f).coerceAtLeast(24f)
            isAntiAlias = true
            setShadowLayer(6f, 0f, 2f, android.graphics.Color.BLACK)
        }
        canvas.drawText(
            overlay.text,
            overlay.x.coerceIn(0f, 1f) * w,
            overlay.y.coerceIn(0f, 1f) * h,
            paint
        )
    }
    return out
}

/**
 * Pre-send editor dialog. Tools: Crop (centre square), Rotate 90°, Draw
 * (drag), Text (tap to place, then type), Blur-face (drag a rectangle over a
 * face — it is blurred on Send), Undo. Send returns the edited copy via
 * [onSend]; Cancel discards everything and the caller keeps the original.
 */
@Composable
fun ImageEditorDialog(
    bitmap: Bitmap,
    onSend: (Bitmap) -> Unit,
    onDismiss: () -> Unit
) {
    var editState by remember { mutableStateOf(ImageEditState()) }
    // Undo history: every committed change pushes the previous state.
    val history = remember { mutableStateListOf<ImageEditState>() }
    var tool by remember { mutableStateOf(EditTool.NONE) }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var blurStart by remember { mutableStateOf<Offset?>(null) }
    var blurCurrent by remember { mutableStateOf<Offset?>(null) }
    var pendingTextPos by remember { mutableStateOf<Offset?>(null) }
    var pendingText by remember { mutableStateOf("") }

    fun pushHistory() {
        history.add(editState)
        if (history.size > 50) history.removeAt(0)
    }
    fun undo() {
        if (history.isNotEmpty()) {
            editState = history.removeAt(history.lastIndex)
        }
    }
    fun toRelative(offset: Offset): Offset {
        val size = previewSize
        if (size.width == 0 || size.height == 0) return Offset.Zero
        return Offset(
            (offset.x / size.width).coerceIn(0f, 1f),
            (offset.y / size.height).coerceIn(0f, 1f)
        )
    }

    val aspect = if (bitmap.height > 0) bitmap.width.toFloat() / bitmap.height else 1f

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit photo") },
        text = {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspect)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black)
                        .onSizeChanged { previewSize = it }
                        .pointerInput(tool) {
                            detectTapGestures { offset ->
                                if (tool == EditTool.TEXT) pendingTextPos = toRelative(offset)
                            }
                        }
                        .pointerInput(tool) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    when (tool) {
                                        EditTool.DRAW -> currentStroke = listOf(toRelative(offset))
                                        EditTool.BLUR -> {
                                            blurStart = toRelative(offset)
                                            blurCurrent = blurStart
                                        }
                                        else -> Unit
                                    }
                                },
                                onDrag = { change, _ ->
                                    when (tool) {
                                        EditTool.DRAW -> currentStroke = currentStroke + toRelative(change.position)
                                        EditTool.BLUR -> blurCurrent = toRelative(change.position)
                                        else -> Unit
                                    }
                                },
                                onDragEnd = {
                                    when (tool) {
                                        EditTool.DRAW -> {
                                            if (currentStroke.size >= 2) {
                                                pushHistory()
                                                editState = editState.copy(strokes = editState.strokes + DrawStroke(currentStroke))
                                            }
                                            currentStroke = emptyList()
                                        }
                                        EditTool.BLUR -> {
                                            val start = blurStart
                                            val end = blurCurrent
                                            if (start != null && end != null) {
                                                pushHistory()
                                                editState = editState.copy(
                                                    blurRects = editState.blurRects + BlurRect(
                                                        left = minOf(start.x, end.x),
                                                        top = minOf(start.y, end.y),
                                                        right = maxOf(start.x, end.x),
                                                        bottom = maxOf(start.y, end.y)
                                                    )
                                                )
                                            }
                                            blurStart = null
                                            blurCurrent = null
                                        }
                                        else -> Unit
                                    }
                                },
                                onDragCancel = {
                                    currentStroke = emptyList()
                                    blurStart = null
                                    blurCurrent = null
                                }
                            )
                        }
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "Photo to edit",
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer { rotationZ = editState.rotationDegrees.toFloat() }
                    )
                    // Overlay: committed strokes / texts / blur rects + in-progress ones.
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val w = size.width
                        val h = size.height
                        for (rect in editState.blurRects) {
                            drawRect(
                                color = Color.Gray.copy(alpha = .55f),
                                topLeft = Offset(rect.left * w, rect.top * h),
                                size = Size((rect.right - rect.left) * w, (rect.bottom - rect.top) * h)
                            )
                        }
                        val start = blurStart
                        val end = blurCurrent
                        if (start != null && end != null) {
                            drawRect(
                                color = Color.White.copy(alpha = .45f),
                                topLeft = Offset(minOf(start.x, end.x) * w, minOf(start.y, end.y) * h),
                                size = Size(kotlin.math.abs(end.x - start.x) * w, kotlin.math.abs(end.y - start.y) * h)
                            )
                        }
                        val allStrokes = editState.strokes +
                            (if (currentStroke.size >= 2) listOf(DrawStroke(currentStroke)) else emptyList())
                        for (stroke in allStrokes) {
                            if (stroke.points.size < 2) continue
                            val path = androidx.compose.ui.graphics.Path()
                            stroke.points.forEachIndexed { i, p ->
                                val point = Offset(p.x * w, p.y * h)
                                if (i == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                            }
                            drawPath(
                                path = path,
                                color = stroke.color,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(
                                    width = (w * 0.012f).coerceAtLeast(4f),
                                    cap = androidx.compose.ui.graphics.StrokeCap.Round
                                )
                            )
                        }
                        for (overlay in editState.texts) {
                            drawContext.canvas.nativeCanvas.drawText(
                                overlay.text,
                                overlay.x * w,
                                overlay.y * h,
                                android.graphics.Paint().apply {
                                    color = android.graphics.Color.WHITE
                                    textSize = (w * 0.06f).coerceAtLeast(24f)
                                    isAntiAlias = true
                                    setShadowLayer(6f, 0f, 2f, android.graphics.Color.BLACK)
                                }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                // Tool bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    IconButton(onClick = {
                        pushHistory()
                        editState = editState.copy(cropSquare = !editState.cropSquare)
                    }) {
                        Icon(
                            Icons.Default.Crop, "Crop to square",
                            tint = if (editState.cropSquare) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = {
                        pushHistory()
                        editState = editState.copy(rotationDegrees = (editState.rotationDegrees + 90) % 360)
                    }) {
                        Icon(Icons.Default.RotateRight, "Rotate 90°")
                    }
                    IconButton(onClick = { tool = if (tool == EditTool.DRAW) EditTool.NONE else EditTool.DRAW }) {
                        Icon(
                            Icons.Default.Brush, "Draw",
                            tint = if (tool == EditTool.DRAW) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { tool = if (tool == EditTool.TEXT) EditTool.NONE else EditTool.TEXT }) {
                        Icon(
                            Icons.Default.TextFields, "Add text",
                            tint = if (tool == EditTool.TEXT) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { tool = if (tool == EditTool.BLUR) EditTool.NONE else EditTool.BLUR }) {
                        Icon(
                            Icons.Default.BlurOn, "Blur a face",
                            tint = if (tool == EditTool.BLUR) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(enabled = history.isNotEmpty(), onClick = { undo() }) {
                        Icon(Icons.Default.Undo, "Undo")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    FilterChip(
                        selected = tool == EditTool.NONE,
                        onClick = { tool = EditTool.NONE },
                        label = { Text("Move / view") }
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when (tool) {
                            EditTool.DRAW -> "Drag to draw"
                            EditTool.TEXT -> "Tap the photo to place text"
                            EditTool.BLUR -> "Drag a box over a face to blur it"
                            EditTool.NONE -> if (editState.cropSquare) "Square crop on" else "Pick a tool above"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }
                if (pendingTextPos != null) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = pendingText,
                            onValueChange = { pendingText = it },
                            label = { Text("Text on photo") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            enabled = pendingText.isNotBlank(),
                            onClick = {
                                val pos = pendingTextPos ?: return@TextButton
                                pushHistory()
                                editState = editState.copy(
                                    texts = editState.texts + TextOverlay(pendingText.trim(), pos.x, pos.y)
                                )
                                pendingText = ""
                                pendingTextPos = null
                            }
                        ) { Text("Add") }
                    }
                }
                if (!editState.isEmpty()) {
                    Text(
                        "Original is preserved until you tap Send.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSend(applyImageEdits(bitmap, editState)) }) {
                Text(if (editState.isEmpty()) "Send original" else "Send edited")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/** Short label for the editor entry point, e.g. under a picked photo. */
@Composable
fun EditPhotoHint() {
    Text(
        "Tap Edit to crop, rotate, draw, add text or blur a face before sending.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp
    )
}
