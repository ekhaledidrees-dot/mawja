package com.khaled.mawja

import androidx.compose.ui.platform.LocalContext
import android.provider.Settings
import android.os.Build
import android.content.Context
import android.animation.ValueAnimator
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

val Quality.label: Int
    get() = when (this) {
        Quality.None -> R.string.q_none
        Quality.VeryWeak -> R.string.q_very_weak
        Quality.Weak -> R.string.q_weak
        Quality.Fair -> R.string.q_fair
        Quality.Good -> R.string.q_good
        Quality.Excellent -> R.string.q_excellent
    }

/** إعداد «إزالة الحركات» في الهاتف. */
private fun animates(context: Context) =
    if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
    else Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f

/** الموجة: ارتفاعها هو قوة الإشارة نفسها، فتُقرأ الحالة قبل الكلام. */
@Composable
fun Wave(quality: Quality, modifier: Modifier = Modifier) {
    val color = quality.color()
    val height by animateFloatAsState(quality.ordinal / 5f, tween(700), label = "height")
    val moving = quality != Quality.None && animates(LocalContext.current)
    val phase = if (moving) {
        rememberInfiniteTransition(label = "wave").animateFloat(
            0f, (2 * PI).toFloat(), infiniteRepeatable(tween(3_200, easing = LinearEasing), RepeatMode.Restart), label = "phase",
        )
    } else {
        null
    }
    Canvas(modifier) {
        val middle = size.height / 2
        val reach = (size.height / 2 - 4.dp.toPx()) * height
        // تتقدم من البداية إلى النهاية في الاتجاهين.
        val sign = if (layoutDirection == LayoutDirection.Rtl) 1f else -1f
        fun draw(scale: Float, shift: Float, alpha: Float, width: Float) {
            val path = Path()
            var x = 0f
            while (x <= size.width) {
                val t = x / size.width
                val envelope = sin(PI * t).toFloat()
                val y = middle + reach * scale * envelope * sin(t * 3.4 * 2 * PI + sign * (phase?.value ?: 0f) + shift).toFloat()
                if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                x += 3f
            }
            drawPath(path, color.copy(alpha = alpha), style = Stroke(width, cap = StrokeCap.Round))
        }
        draw(0.55f, 1.1f, 0.28f, 2.dp.toPx())
        draw(1f, 0f, 1f, 3.5.dp.toPx())
    }
}

@Composable
fun Bars(quality: Quality, modifier: Modifier = Modifier) {
    val on = quality.color()
    val off = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    val name = stringResource(quality.label)
    Canvas(modifier.size(24.dp, 18.dp).semantics { contentDescription = name }) {
        val gap = 2.dp.toPx()
        val width = (size.width - gap * 4) / 5
        repeat(5) { index ->
            val barHeight = size.height * (index + 1.5f) / 5.5f
            val place = if (layoutDirection == LayoutDirection.Rtl) 4 - index else index
            drawRoundRect(
                color = if (index < quality.ordinal) on else off,
                topLeft = Offset(place * (width + gap), size.height - barHeight),
                size = Size(width, barHeight),
                cornerRadius = CornerRadius(width / 2),
            )
        }
    }
}

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
fun Quiet(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = color)
}

@Composable
fun MainButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled) {
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/** طلب إذن: زر يقول النتيجة، وسطر واحد بسببه. */
@Composable
fun Ask(@DrawableRes icon: Int, button: String, why: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
        if (why != null) Quiet(why)
        MainButton(button, onClick = onClick)
    }
}

@Composable
fun Fact(name: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Quiet(name)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}
