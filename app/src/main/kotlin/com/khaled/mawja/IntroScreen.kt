package com.khaled.mawja

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private enum class Card(@DrawableRes val icon: Int, @StringRes val title: Int, @StringRes val text: Int) {
    What(R.drawable.ic_public, R.string.tour_1, R.string.tour_1_text),
    Lock(R.drawable.ic_cell_tower, R.string.tour_2, R.string.tour_2_text),
    Router(R.drawable.ic_router, R.string.tour_3, R.string.tour_3_text),
    Usage(R.drawable.ic_bar_chart, R.string.tour_4, R.string.tour_4_text),
    Shield(R.drawable.ic_shield, R.string.tour_5, R.string.tour_5_text),
}

/** بطاقات التعريف: مرة عند أول فتح، ثم من الإعدادات. onDone(true): إلى فحص النت. */
@Composable
fun IntroScreen(start: Int = 0, onDone: (Boolean) -> Unit) {
    val pager = rememberPagerState(start) { Card.entries.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == Card.entries.lastIndex
    fun go(step: Int) {
        scope.launch { pager.animateScrollToPage(pager.currentPage + step) }
    }
    BackHandler { if (pager.currentPage > 0) go(-1) else onDone(false) }
    val title = stringResource(Card.entries[pager.currentPage].title)
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            TextButton({ onDone(false) }, Modifier.align(Alignment.End).padding(horizontal = 8.dp)) { Text(stringResource(R.string.tour_skip)) }
            // قارئ الشاشة يقرأ عنوان البطاقة الجديدة عند الانتقال.
            HorizontalPager(pager, Modifier.weight(1f).semantics { paneTitle = title }) { CardPage(Card.entries[it]) }
            Dots(pager.currentPage, Card.entries.size)
            MainButton(
                stringResource(if (last) R.string.tour_start else R.string.tour_next),
                Modifier.padding(horizontal = 24.dp, vertical = 16.dp).widthIn(max = 480.dp),
            ) { if (last) onDone(true) else go(1) }
        }
    }
}

@Composable
private fun CardPage(card: Card) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val scroll = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp)
    // الهاتف بالعرض: الأيقونة بجانب الكلام بدل أن تدفعه خارج الشاشة.
    if (maxWidth > maxHeight) {
        Row(scroll, Arrangement.spacedBy(32.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            Badge(card.icon)
            Words(card, TextAlign.Start, Modifier.weight(1f, fill = false))
        }
    } else {
        Column(scroll, Arrangement.spacedBy(32.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Badge(card.icon)
            Words(card, TextAlign.Center)
        }
    }
}

@Composable
private fun Badge(@DrawableRes icon: Int) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.size(136.dp).background(scheme.surfaceContainer, CircleShape), Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(72.dp), tint = scheme.primary)
    }
}

@Composable
private fun Words(card: Card, align: TextAlign, modifier: Modifier = Modifier) {
    Column(modifier.widthIn(max = 480.dp), Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(card.title), Modifier.fillMaxWidth().semantics { heading() },
            style = MaterialTheme.typography.headlineMedium, textAlign = align,
        )
        Text(
            stringResource(card.text), Modifier.fillMaxWidth(),
            // سطران دائمًا، متوازنان: لا تقفز الأيقونة بين بطاقة وأخرى، ولا تبقى كلمة وحدها.
            style = MaterialTheme.typography.bodyLarge.copy(lineBreak = LineBreak.Heading), color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = align, minLines = 2,
        )
    }
}

@Composable
private fun Dots(at: Int, count: Int) {
    val place = stringResource(R.string.tour_place, ltr("${at + 1}"), ltr("$count"))
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.semantics { contentDescription = place }, Arrangement.spacedBy(8.dp)) {
        repeat(count) { Box(Modifier.size(8.dp).background(if (it == at) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.3f), CircleShape)) }
    }
}
