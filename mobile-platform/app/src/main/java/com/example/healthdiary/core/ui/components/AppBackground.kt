package com.example.healthdiary.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.IntSize
import com.example.healthdiary.core.ui.theme.SageGreen

/**
 * Признак того, что фон уже нарисован родителем.
 *
 * Вкладки лежат в pager'е поверх одного общего фона. Чтобы декор
 * не рисовался трижды во время свайпа (это заметно по кадрам),
 * родитель сообщает об этом через CompositionLocal, а экраны
 * получают прозрачную обёртку.
 */
val LocalAppBackgroundProvided = compositionLocalOf { false }

/**
 * Фон экранов приложения: «классический гербарий».
 *
 * v230: выбран вариант «Классический» из превью гербария — тёплая
 * бумага (#FCFAF5 → #F8F2E6 → #F2E8D4) и листья, нарисованные
 * тонкой линией: контур, центральная и боковые прожилки, лёгкая
 * заливка 10 %. Размытия нет — рисунок читается как гербарий на
 * странице, а не как тень.
 *
 * Прежний «тени зелёных растений» (v215–v226) остался в истории:
 * размытые силуэты заменены контуром, поэтому `BlurMaskFilter` и
 * растр больше не нужны — в кадре только `drawPath` по готовым
 * путям, которые пересобираются лишь при смене размера окна.
 *
 * Тёмная тема остаётся тёмной: градиент строится из фонового цвета
 * темы, а контур листа рисуется светло-шалфейным, чтобы рисунок был
 * виден, но не «светил».
 *
 * @param leafAlpha общая прозрачность рисунка (1f — как на макете)
 */
@Composable
fun AppBackground(
    modifier: Modifier = Modifier,
    leafAlpha: Float = 1f,
    content: @Composable BoxScope.() -> Unit
) {

    // Родитель уже нарисовал фон — не дублируем декор.
    if (LocalAppBackgroundProvided.current) {

        Box(modifier = modifier.fillMaxSize(), content = content)
        return
    }

    val background = MaterialTheme.colorScheme.background
    val light = background.luminance() > 0.5f

    /*
     * Бумага гербария в светлой теме и прежний шалфейный переход
     * в тёмной. Градиент строится один раз на тему.
     */
    val baseBrush = remember(background, light) {
        if (light) {
            Brush.verticalGradient(
                colors = listOf(
                    Color(0xFFFCFAF5),
                    Color(0xFFF8F2E6),
                    Color(0xFFF2E8D4)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    background,
                    lerp(background, SageGreen, 0.05f),
                    lerp(background, SageGreen, 0.16f)
                )
            )
        }
    }

    val windowSize: IntSize = androidx.compose.ui.platform.LocalWindowInfo
        .current.containerSize

    val cache = remember(windowSize, light) { HerbariumCache(light) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBrush)
            .drawWithCache {

                /*
                 * «Спокойный» размер: клавиатура меняет только высоту,
                 * и листья не должны ехать за анимацией IME.
                 */
                val geometry = cache.geometry(
                    Size(size.width, size.height)
                )

                val orbs = cache.orbs(geometry)
                val leaves = cache.leaves(geometry, leafAlpha)

                onDrawBehind {

                    orbs.forEach { orb ->
                        drawCircle(
                            brush = orb.brush,
                            radius = orb.radius,
                            center = orb.center
                        )
                    }

                    leaves.forEach { leaf ->
                        drawPath(leaf.body, leaf.fill)
                        drawPath(
                            path = leaf.body,
                            color = leaf.stroke,
                            style = Stroke(width = leaf.strokeWidth)
                        )
                        leaf.veins.forEach { vein ->
                            drawPath(
                                path = vein,
                                color = leaf.vein,
                                style = Stroke(width = leaf.veinWidth)
                            )
                        }
                    }
                }
            }
    ) {
        content()
    }
}

/** Цвет «туши» гербария в светлой теме. */
private val LEAF_INK_LIGHT = Color(0xFF578759)

/** Контур в тёмной теме: светлый шалфей, чтобы рисунок был виден. */
private val LEAF_INK_DARK = Color(0xFFA7C9AE)

/**
 * Кэш рисунка: световые пятна и листья.
 *
 * Поля обычные (не `mutableStateOf`): отрисовка не должна запускать
 * рекомпозицию, а меняются значения только при смене размера окна.
 */
private class HerbariumCache(private val light: Boolean) {

    private var committed: Size = Size.Zero
    private var orbs: List<Orb>? = null
    private var leaves: List<LeafArt>? = null
    private var leavesAlpha: Float = Float.NaN

    /** Размер, под который строится рисунок (см. [AppBackground]). */
    fun geometry(size: Size): Size {

        if (size.width <= 0f || size.height <= 0f) return committed

        if (committed == Size.Zero || size.width != committed.width) {
            committed = size
        }

        return committed
    }

    fun orbs(geometry: Size): List<Orb> {

        orbs?.let { return it }

        val built = buildOrbs(geometry.width, geometry.height, light)
        orbs = built
        return built
    }

    fun leaves(geometry: Size, leafAlpha: Float): List<LeafArt> {

        leaves?.let { current ->
            if (leavesAlpha == leafAlpha) return current
        }

        val built = buildLeaves(geometry.width, geometry.height, leafAlpha, light)

        leaves = built
        leavesAlpha = leafAlpha

        return built
    }
}

/** Световое пятно поверх градиента. */
private class Orb(
    val brush: Brush,
    val radius: Float,
    val center: Offset
)

/**
 * Лист гербария: тело, контур, прожилки и их кисти.
 *
 * Кисти — просто цвета с прозрачностью; толщина линии задаётся в
 * пикселях слоя. Размытия нет, поэтому `Paint` не нужен и кадр
 * обходится `drawPath` по готовым путям.
 */
private class LeafArt(
    val body: Path,
    val veins: List<Path>,
    val fill: Color,
    val stroke: Color,
    val vein: Color,
    val strokeWidth: Float,
    val veinWidth: Float
)

/**
 * Пятна «бумаги»: тёплое сверху слева, песочное справа и зелёное
 * снизу — те же, что в макете «Классический».
 */
private fun buildOrbs(width: Float, height: Float, light: Boolean): List<Orb> {

    if (!light) {
        return listOf(
            Orb(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.42f),
                        Color.Transparent
                    ),
                    center = Offset(width * 0.16f, height * 0.06f),
                    radius = width * 0.85f
                ),
                radius = width * 0.85f,
                center = Offset(width * 0.16f, height * 0.06f)
            ),
            Orb(
                brush = Brush.radialGradient(
                    colors = listOf(
                        SageGreen.copy(alpha = 0.12f),
                        Color.Transparent
                    ),
                    center = Offset(width * 0.94f, height * 0.08f),
                    radius = width * 0.6f
                ),
                radius = width * 0.6f,
                center = Offset(width * 0.94f, height * 0.08f)
            ),
            Orb(
                brush = Brush.radialGradient(
                    colors = listOf(
                        SageGreen.copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = Offset(width * 0.98f, height * 1.02f),
                    radius = width * 0.95f
                ),
                radius = width * 0.95f,
                center = Offset(width * 0.98f, height * 1.02f)
            )
        )
    }

    return listOf(
        Orb(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFFFFFDF6).copy(alpha = 0.28f),
                    Color.Transparent
                ),
                center = Offset(width * 0.12f, height * 0.03f),
                radius = width * 0.62f
            ),
            radius = width * 0.62f,
            center = Offset(width * 0.12f, height * 0.03f)
        ),
        Orb(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFFCDC6A4).copy(alpha = 0.08f),
                    Color.Transparent
                ),
                center = Offset(width * 0.94f, height * 0.08f),
                radius = width * 0.60f
            ),
            radius = width * 0.60f,
            center = Offset(width * 0.94f, height * 0.08f)
        ),
        Orb(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFFA6B284).copy(alpha = 0.11f),
                    Color.Transparent
                ),
                center = Offset(width * 0.97f, height * 1.02f),
                radius = width * 0.95f
            ),
            radius = width * 0.95f,
            center = Offset(width * 0.97f, height * 1.02f)
        )
    )
}

/**
 * Лист в долях экрана: композиция одинакова на телефоне и планшете.
 *
 * Поля повторяют макет «Классический»: `originX/originY` — точка
 * основания листа, `width/height` — его размер, дальше поворот и
 * относительная плотность линии (0…1).
 */
private data class LeafSpec(
    val originX: Float,
    val originY: Float,
    val width: Float,
    val height: Float,
    val rotation: Float,
    val alpha: Float
)

/**
 * Композиция «Гербарий · классический» (9 средних листьев по краям,
 * с заходом за границу экрана) — вариант, выбранный в превью.
 */
private val HERBARIUM_LEAVES = listOf(
    LeafSpec(0.01f, 1.00f, 0.46f, 0.20f, -34f, 1.00f),
    LeafSpec(0.03f, 0.68f, 0.32f, 0.14f, -60f, 0.90f),
    LeafSpec(0.02f, 0.24f, 0.23f, 0.10f, -26f, 0.80f),
    LeafSpec(0.96f, 0.03f, 0.44f, 0.19f, 148f, 0.95f),
    LeafSpec(0.96f, 0.44f, 0.28f, 0.12f, 104f, 0.82f),
    LeafSpec(0.92f, 0.98f, 0.32f, 0.14f, -146f, 0.90f),
    LeafSpec(0.46f, 1.00f, 0.23f, 0.10f, -6f, 0.78f),
    LeafSpec(0.31f, 0.02f, 0.19f, 0.08f, 18f, 0.68f),
    LeafSpec(0.80f, 0.70f, 0.16f, 0.07f, 50f, 0.55f)
)

/** Доля ширины листа, которая приходится на контур. */
private const val STROKE_SHARE = 0.0055f

private fun buildLeaves(
    width: Float,
    height: Float,
    leafAlpha: Float,
    light: Boolean
): List<LeafArt> {

    val ink = if (light) LEAF_INK_LIGHT else LEAF_INK_DARK

    return HERBARIUM_LEAVES.map { spec ->

        val rad = Math.toRadians(spec.rotation.toDouble()).toFloat()

        val leafWidth = spec.width * width

        val body = buildBody(spec, width, height, rad)

        val strokePx = (leafWidth * STROKE_SHARE).coerceIn(1.0f, 2.4f)

        LeafArt(
            body = body,
            veins = buildVeins(spec, width, height, rad),
            fill = ink.copy(
                alpha = (0.10f * spec.alpha * leafAlpha).coerceIn(0f, 1f)
            ),
            stroke = ink.copy(
                alpha = (0.62f * spec.alpha * leafAlpha).coerceIn(0f, 1f)
            ),
            vein = ink.copy(
                alpha = (0.42f * spec.alpha * leafAlpha).coerceIn(0f, 1f)
            ),
            strokeWidth = strokePx,
            veinWidth = (strokePx * 0.75f).coerceAtLeast(0.7f)
        )
    }
}

/** Точка в локальных координатах листа. */
private data class P(val x: Float, val y: Float)

/** Поворот точки листа вокруг его основания и перенос на экран. */
private fun place(
    originX: Float,
    originY: Float,
    x: Float,
    y: Float,
    rad: Float
): Offset {

    val cos = kotlin.math.cos(rad)
    val sin = kotlin.math.sin(rad)

    return Offset(
        x = originX + x * cos - y * sin,
        y = originY + x * sin + y * cos
    )
}

/** Тело листа: широкая пластина с заострённым кончиком. */
private fun buildBody(
    spec: LeafSpec,
    width: Float,
    height: Float,
    rad: Float
): Path {

    val w = spec.width * width
    val h = spec.height * height

    val ox = spec.originX * width
    val oy = spec.originY * height
    fun at(x: Float, y: Float) = place(ox, oy, x, y, rad)

    val start = at(0f, 0f)
    val c1 = at(w * 0.14f, -h * 0.52f)
    val c2 = at(w * 0.58f, -h * 0.96f)
    val tip = at(w, -h)
    val c3 = at(w * 0.66f, -h * 0.50f)
    val c4 = at(w * 0.30f, -h * 0.16f)

    return Path().apply {
        moveTo(start.x, start.y)
        cubicTo(c1.x, c1.y, c2.x, c2.y, tip.x, tip.y)
        cubicTo(c3.x, c3.y, c4.x, c4.y, start.x, start.y)
        close()
    }
}

/**
 * Прожилки: центральная от основания к кончику и по три боковых в
 * каждую сторону — как на рисунке гербария. Боковые жилки идут от
 * центральной к кромке пластины, поэтому всегда остаются внутри листа.
 */
private fun buildVeins(
    spec: LeafSpec,
    width: Float,
    height: Float,
    rad: Float
): List<Path> {

    val w = spec.width * width
    val h = spec.height * height

    val ox = spec.originX * width
    val oy = spec.originY * height

    fun at(x: Float, y: Float) = place(ox, oy, x, y, rad)

    val start = at(0f, 0f)
    val tip = at(w, -h)

    val veins = mutableListOf(
        Path().apply {
            moveTo(start.x, start.y)
            lineTo(tip.x, tip.y)
        }
    )

    listOf(0.28f, 0.52f, 0.76f).forEach { t ->

        val center = at(w * t, -h * t)

        // Точки на верхней и нижней кромке при том же параметре:
        // верхняя — основной контур, нижняя — обратная кривая.
        val upper = at(
            cubic(w * 0.14f, w * 0.58f, w, t),
            cubic(-h * 0.52f, -h * 0.96f, -h, t)
        )
        val lower = at(
            cubic(w * 0.30f, w * 0.66f, w, t),
            cubic(-h * 0.16f, -h * 0.50f, -h, t)
        )

        listOf(upper, lower).forEach { edge ->

            val point = Offset(
                x = center.x + (edge.x - center.x) * 0.88f,
                y = center.y + (edge.y - center.y) * 0.88f
            )

            veins += Path().apply {
                moveTo(center.x, center.y)
                lineTo(point.x, point.y)
            }
        }
    }

    return veins
}

/** Точка кубической кривой: p0 = (0, 0), p3 = (a3, b3) на конце. */
private fun cubic(c1: Float, c2: Float, c3: Float, t: Float): Float {

    val mt = 1f - t

    return 3f * mt * mt * t * c1 + 3f * mt * t * t * c2 + t * t * t * c3
}