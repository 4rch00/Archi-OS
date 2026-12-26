package com.nuvio.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio

internal const val AppIntroMinDurationMs = 1500L

private const val FinalPoseSeconds = 1.12f
private const val NameWidth = 498f
private const val NameHeight = 112f

// The zero lights up first, like a switch.
private val LetterStarts = floatArrayOf(0.26f, 0.33f, 0.40f, 0.47f, 0.54f, 0f, 0.61f)

/** The Archi OS start-up animation, the same as on the TV: the zero, the other letters, then the maker's name. */
@Composable
internal fun AppIntroContent(modifier: Modifier = Modifier) {
    var seconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var previous = withFrameNanos { it }
        while (seconds < FinalPoseSeconds) {
            withFrameNanos { frame ->
                // A stalled frame during start-up must not skip part of the animation.
                seconds += (frame - previous).coerceIn(0L, 50_000_000L) / 1_000_000_000f
                previous = frame
            }
        }
    }
    val letters = remember { Letters.map { PathParser().parsePathString(it).toPath() } }
    val maker = remember { PathParser().parsePathString(MAKER).toPath() }
    Canvas(modifier = modifier.fillMaxSize().background(MaterialTheme.nuvio.colors.background)) {
        val unit = minOf(size.width * 0.72f, 400.dp.toPx()) / NameWidth
        translate(size.width / 2f - NameWidth * unit / 2f, size.height / 2f - NameHeight * unit / 2f) {
            scale(unit, unit, pivot = Offset.Zero) {
                letters.forEachIndexed { index, letter ->
                    drawPath(letter, Color(0xFFECECEA), alpha = shown(LetterStarts[index], 0.32f, seconds))
                }
                drawPath(maker, Color(0xFF8C8C8A), alpha = shown(0.82f, 0.30f, seconds))
            }
        }
    }
}

private fun shown(from: Float, over: Float, now: Float): Float {
    val k = ((now - from) / over).coerceIn(0f, 1f)
    return k * k * (3f - 2f * k)
}

// The outlines of docs/brand/archi-os.svg.
private val Letters = listOf(
    "M33.6 1.3H37.3V49.3H49.4V52.9H37.3V71H33.6V52.9H0V49.2ZM33.6 49.3V7.7L4.4 49.3Z",
    "M127.5 71H74V1.4H101.1Q109.8 1.4 115.3 4.5Q120.7 7.5 123.7 12.7Q126.7 17.9 126.7 24.2Q126.7 32 121.9 38.15Q117.1 44.3 109.8 46.3ZM80.3 5.1 107.5 43.1Q114.2 41.7 118.6 36.4Q123 31.1 123 24.2Q123 18.7 120.3 14.2Q117.6 9.7 112.7 7.3Q108.3 5.1 101.2 5.1ZM77.7 7.5V43.4H103.4ZM77.7 67.3H120.5L105.9 47L102.8 47.1H77.7Z",
    "M201.4 44.7Q201.5 57.8 193.9 65.15Q186.3 72.5 173 72.5Q165.1 72.5 158.45 68.9Q151.8 65.3 147.9 58.7Q144 52.1 144 43.5V28.9Q144 20.4 147.75 13.8Q151.5 7.2 158.05 3.55Q164.6 -0.1 172.7 -0.1Q186 -0.1 193.55 7.15Q201.1 14.4 201.2 27.6H183.2Q183.1 22.5 180.45 19.7Q177.8 16.9 172.7 16.9Q168.1 16.9 165.1 19.8Q162.1 22.7 162.1 28V44.3Q162.1 49.6 165.25 52.55Q168.4 55.5 173 55.5Q183.5 55.5 183.5 44.7Z",
    "M219.9 71V1.4H223.6V21.1Q233.9 21.1 243.1 25.05Q252.3 29 259.2 36.05Q266.1 43.1 269.8 52.2V1.4H273.5V71H269.8Q269.8 58.5 263.6 47.85Q257.4 37.2 246.75 31Q236.1 24.8 223.6 24.8V71Z",
    "M298.2 19V1.4H343.2V19H322.5V53.4H343.2V71H298.2V53.4H318.9V19Z",
    "M418.2 49Q418.2 55.4 415.05 60.8Q411.9 66.2 406.5 69.35Q401.1 72.5 394.7 72.5Q388.3 72.5 382.9 69.35Q377.5 66.2 374.35 60.8Q371.2 55.4 371.2 49V23.5Q371.2 17.1 374.35 11.7Q377.5 6.3 382.9 3.15Q388.3 0 394.7 0Q401.1 0 406.5 3.15Q411.9 6.3 415.05 11.7Q418.2 17.1 418.2 23.5ZM374.8 49Q374.8 52.4 376.1 56L411.4 12.9Q408.7 8.7 404.3 6.2Q399.9 3.7 394.7 3.7Q389.3 3.7 384.75 6.35Q380.2 9 377.5 13.55Q374.8 18.1 374.8 23.5ZM414.6 23.5Q414.6 20.1 413.3 16.5L378 59.6Q380.7 63.9 385.1 66.4Q389.5 68.9 394.7 68.9Q400.1 68.9 404.65 66.2Q409.2 63.5 411.9 58.95Q414.6 54.4 414.6 49Z",
    "M439.1 45.4H455.4Q455.3 51.1 458.8 54.1Q462.3 57.1 468.6 57.1Q473.8 57.1 476.8 55.4Q479.8 53.7 479.8 50.2Q479.8 47.3 476.75 46Q473.7 44.7 470.7 44.15Q467.7 43.6 467 43.5Q459.3 42 453.7 39.85Q448.1 37.7 444.3 33.3Q440.5 28.9 440.5 21.7Q440.5 14.5 444.3 9.45Q448.1 4.4 454.45 1.9Q460.8 -0.6 468.3 -0.6Q477.4 -0.6 484.05 2.8Q490.7 6.2 494.5 13.1Q496.4 16.4 496.8 19.45Q497.2 22.5 497.2 25.4H480.9Q480.9 20 478 17.45Q475.1 14.9 469 14.9Q464.1 14.9 461.4 16.6Q458.7 18.3 458.7 21.2Q458.7 24.4 462.3 25.9Q465.9 27.4 471.4 28.6Q480.4 30.4 485.45 32.05Q490.5 33.7 494.2 37.9Q497.9 42.1 497.9 49.7Q497.9 56.9 493.9 62.1Q489.9 67.3 483.35 70.05Q476.8 72.8 469.2 72.8Q454.7 72.8 446.85 65.95Q439 59.1 439.1 45.4Z",
)
private const val MAKER =
    "M205.85 105.22Q204.87 105.22 204.27 104.88Q203.67 104.55 203.34 104.11Q203.02 103.68 202.84 103.4H202.65V105H201.04V91.18H202.71V96.29H202.84Q203.02 96.01 203.33 95.59Q203.65 95.17 204.24 94.83Q204.83 94.5 205.85 94.5Q207.14 94.5 208.13 95.15Q209.12 95.8 209.68 97Q210.24 98.2 210.24 99.84Q210.24 101.49 209.69 102.7Q209.13 103.91 208.14 104.56Q207.15 105.22 205.85 105.22ZM205.6 103.73Q206.58 103.73 207.23 103.2Q207.89 102.68 208.22 101.79Q208.55 100.91 208.55 99.82Q208.55 98.75 208.22 97.88Q207.9 97.01 207.24 96.5Q206.59 95.99 205.6 95.99Q204.65 95.99 204 96.47Q203.35 96.96 203.02 97.81Q202.69 98.67 202.69 99.82Q202.69 100.97 203.03 101.85Q203.36 102.74 204.01 103.23Q204.67 103.73 205.6 103.73Z M215.91 108.76 216.33 107.31 216.51 107.36Q217.02 107.49 217.44 107.43Q217.86 107.37 218.19 107.01Q218.52 106.66 218.77 105.92L219.07 105.06L215.11 94.63H216.94L219.14 100.78Q219.5 101.74 219.74 102.69Q219.98 103.64 220.25 104.53H219.64Q219.91 103.64 220.15 102.69Q220.4 101.73 220.74 100.78L222.97 94.63H224.79L220.23 106.55Q219.91 107.38 219.47 107.91Q219.03 108.44 218.45 108.7Q217.86 108.95 217.13 108.95Q216.69 108.95 216.36 108.89Q216.04 108.82 215.91 108.76Z M237.91 105 242.93 91.18H244.97L250.06 105H248.2L245.27 96.8Q245 96.04 244.64 94.9Q244.29 93.77 243.78 92H244.11Q243.61 93.78 243.24 94.94Q242.88 96.09 242.63 96.8L239.79 105ZM240.44 101.14V99.6H247.53V101.14Z M255.4 105V94.63H257.02V96.22H257.13Q257.42 95.44 258.16 94.96Q258.89 94.48 259.82 94.48Q260.01 94.48 260.26 94.49Q260.52 94.5 260.66 94.51V96.19Q260.59 96.17 260.29 96.13Q260 96.09 259.66 96.09Q258.92 96.09 258.33 96.4Q257.74 96.72 257.41 97.26Q257.07 97.8 257.07 98.51V105Z M270.18 105.22Q268.77 105.22 267.71 104.55Q266.64 103.89 266.05 102.68Q265.46 101.47 265.46 99.88Q265.46 98.26 266.05 97.04Q266.64 95.83 267.71 95.17Q268.77 94.5 270.18 94.5Q270.93 94.5 271.6 94.69Q272.27 94.89 272.82 95.25Q273.37 95.62 273.77 96.15Q274.17 96.69 274.38 97.36L272.78 97.82Q272.66 97.42 272.43 97.09Q272.2 96.75 271.87 96.51Q271.54 96.26 271.12 96.13Q270.69 95.99 270.18 95.99Q269.14 95.99 268.47 96.53Q267.8 97.08 267.48 97.96Q267.15 98.84 267.15 99.88Q267.15 100.9 267.48 101.78Q267.8 102.65 268.47 103.19Q269.14 103.73 270.18 103.73Q270.7 103.73 271.13 103.59Q271.57 103.45 271.91 103.2Q272.25 102.94 272.48 102.59Q272.71 102.24 272.82 101.82L274.42 102.27Q274.21 102.97 273.81 103.51Q273.41 104.05 272.85 104.44Q272.29 104.82 271.62 105.02Q270.94 105.22 270.18 105.22Z M281.88 98.78V105H280.21V91.18H281.88V97.14H281.59Q282.07 95.7 282.94 95.1Q283.82 94.5 285 94.5Q286.05 94.5 286.84 94.93Q287.63 95.36 288.07 96.23Q288.52 97.1 288.52 98.41V105H286.84V98.55Q286.84 97.36 286.21 96.68Q285.58 96 284.5 96Q283.76 96 283.16 96.33Q282.57 96.65 282.23 97.27Q281.88 97.89 281.88 98.78Z M294.85 105V94.63H296.52V105ZM295.69 92.93Q295.22 92.93 294.87 92.61Q294.53 92.28 294.53 91.83Q294.53 91.36 294.87 91.04Q295.22 90.72 295.69 90.72Q296.17 90.72 296.52 91.04Q296.86 91.36 296.86 91.83Q296.86 92.28 296.52 92.61Q296.17 92.93 295.69 92.93Z"
