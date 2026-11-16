// Modified by Leonardo Merza, 2026. See NOTICE.
package com.prudnikweb.hypernova.ui.fx

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap

/** Cells a side in the one noise tile: a couple of hundred, so the repeat isn't seen. */
internal const val GRAIN_TILE_CELLS = 192

/** A noise cell's side: reads like a desktop's 1.5 CSS px at twice the distance. */
private val grainCell = 1.1.dp

/** The most opaque a cell gets, of 255. */
private const val GRAIN_MAX_ALPHA = 90

/** The noise's fixed seed: every process makes exactly the same tile, so screenshots match across runs. */
internal const val GRAIN_NOISE_SEED = 0x6E6F697365L

/**
 * The one noise tile of the process: made once, off the main thread, the first time a [Grain] asks for it, then shared
 * by every grain. Until it's [ready] the grains draw nothing.
 */
internal object NoiseTileStore {
    private val readyState = mutableStateOf<ImageBitmap?>(null)
    private val making = Mutex()

    /** The tile, or null while it's still being made. Snapshot state, so a grain waiting for it draws once it lands. */
    internal val ready: ImageBitmap? get() = readyState.value

    /** Where the tile is made: a background thread. Tests may hold it back with their own dispatcher. */
    internal var maker: CoroutineDispatcher = Dispatchers.Default

    /** How many times a grain has drawn the tile: tests only read it. */
    internal var drawsForTests: Int = 0

    /** Makes the tile if no one has yet; returns at once when it's there. */
    internal suspend fun ensure() {
        if (readyState.value != null) return
        making.withLock {
            if (readyState.value != null) return
            val tile = withContext(maker) { makeGrainTileBitmap().asImageBitmap() }
            readyState.value = tile
        }
    }

    /** For tests: forget the tile and the counters, and make tiles on the background again. */
    internal fun forgetForTests() {
        readyState.value = null
        maker = Dispatchers.Default
        drawsForTests = 0
    }
}

/** Makes the noise tile's bitmap from [GRAIN_NOISE_SEED]: the same pixels, in the same order, in every process. */
internal fun makeGrainTileBitmap(): Bitmap {
    val side = GRAIN_TILE_CELLS
    return Bitmap.createBitmap(grainPixels(side, GRAIN_NOISE_SEED), side, side, Bitmap.Config.ARGB_8888)
}

/**
 * The tile's pixels, row by row: each cell a grey (0..255) at an alpha (0..90 of 255), as ARGB, scattered by a
 * hash of [seed] and the cell's index. A pure function of its arguments: it uses no shared or library random source,
 * so its output can't change with the process, the thread or the Kotlin version.
 */
internal fun grainPixels(side: Int, seed: Long): IntArray = IntArray(side * side) { index ->
    val h = mixBits(seed + (index + 1).toLong() * -0x61c8864680b583ebL)
    val grey = (((h ushr 32) and 0xFFFFFFFFL) % 256).toInt()
    val alpha = ((h and 0xFFFFFFFFL) % (GRAIN_MAX_ALPHA + 1)).toInt()
    (alpha shl 24) or (grey shl 16) or (grey shl 8) or grey
}

/**
 * How many whole cells, right and down, the layer is moved back (up and to the start) for the pattern number
 * [pattern]: each in 0 until [tileCells]. A pure function of [pattern], scattered so that neighbouring numbers land
 * far apart.
 */
internal fun grainShiftCells(pattern: Int, tileCells: Int): Pair<Int, Int> {
    val h = mixBits(pattern.toLong() * -0x61c8864680b583ebL + 0x632BE59BD9B4E019L)
    val x = ((h ushr 32) and 0xFFFFFFFFL) % tileCells
    val y = (h and 0xFFFFFFFFL) % tileCells
    return x.toInt() to y.toInt()
}

/** The layer's translation in pixels for [pattern], with cells [cellPx] wide: up and to the start, whole cells. */
internal fun grainTranslation(pattern: Int, cellPx: Float): Pair<Float, Float> {
    val (dx, dy) = grainShiftCells(pattern, GRAIN_TILE_CELLS)
    return -dx * cellPx to -dy * cellPx
}

/** A 64-bit finaliser (SplitMix64's): every input bit moves about half the output bits. */
private fun mixBits(seed: Long): Long {
    var z = seed
    z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
    z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
    return z xor (z ushr 31)
}

/**
 * Fine grey film grain laid over a whole screen, blended as an overlay at [opacity]. It shows a new pattern each time
 * the shared clock's grain number moves, at no drawing cost: the noise tile is drawn once and only its layer is moved.
 * It takes no input and a screen reader hears nothing of it.
 */
@Composable
fun Grain(modifier: Modifier = Modifier, opacity: Float = 0.32f) {
    LaunchedEffect(Unit) { NoiseTileStore.ensure() }
    val tile = NoiseTileStore.ready
    val clock = LocalAmbient.current
    val cellPx = with(LocalDensity.current) { grainCell.toPx() }

    if (tile == null) {
        // The first frame never waits for the tile: until it's made, nothing is drawn.
        Spacer(modifier)
        return
    }
    Spacer(
        modifier
            .clipToBounds()
            .graphicsLayer {
                // Read only here: a new pattern updates the layer without recomposing or drawing again.
                val (tx, ty) = grainTranslation(clock.grain, cellPx)
                translationX = tx
                translationY = ty
            }
            .drawBehind { drawGrainTile(tile, cellPx, opacity) },
    )
}

/** Draws [tile] repeated over the area plus one tile each way, its cells [cellPx] wide, as an overlay at [opacity]. */
private fun DrawScope.drawGrainTile(tile: ImageBitmap, cellPx: Float, opacity: Float) {
    NoiseTileStore.drawsForTests++
    val brush = ShaderBrush(ImageShader(tile, TileMode.Repeated, TileMode.Repeated))
    val tileCells = GRAIN_TILE_CELLS.toFloat()
    // In cell units: the area itself and one more tile right and down, which the layer's move brings into view.
    val cover = Size(size.width / cellPx + tileCells, size.height / cellPx + tileCells)
    scale(cellPx, pivot = Offset.Zero) {
        drawRect(brush = brush, topLeft = Offset.Zero, size = cover, alpha = opacity, blendMode = BlendMode.Overlay)
    }
}
