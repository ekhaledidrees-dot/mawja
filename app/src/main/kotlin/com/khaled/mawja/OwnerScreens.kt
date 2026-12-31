package com.khaled.mawja

import android.content.ClipData
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** حسابات صاحب التطبيق وروابطه. تُغيَّر من هنا وحده. */
object Owner {
    const val SITE = "https://khaledidrees.com"
    const val LINKEDIN = "https://www.linkedin.com/in/khaled-idrees-a4707b210/"
    const val FACEBOOK = "https://www.facebook.com/khald.adrys.894170"
    const val SHAM_NAME = "خالد ادريس الخاني"
    const val SHAM_CODE = "402cea97ca3c2015b82def4814d45418"
    const val PAYPAL = "fadyamr@gmail.com"
    const val PAYPAL_HOME = "https://www.paypal.com"
    const val WHATSAPP = "963951816852"
    val AMOUNTS = listOf(2, 5, 10, 20)
}

enum class OwnerPage { Cards, About, Support, Privacy }

@Composable
fun OwnerPages(page: OwnerPage, onPage: (OwnerPage?) -> Unit) {
    val back = { onPage(null) }
    if (page != OwnerPage.Cards) BackHandler(onBack = back)
    when (page) {
        OwnerPage.Cards -> CardsScreen(onSupport = { onPage(OwnerPage.Support) }, onDone = back)
        OwnerPage.About -> PageFrame(stringResource(R.string.about), back) { AboutScreen { onPage(OwnerPage.Support) } }
        OwnerPage.Support -> PageFrame(stringResource(R.string.support), back) { SupportScreen() }
        OwnerPage.Privacy -> PageFrame(stringResource(R.string.privacy), back) { PrivacyScreen() }
    }
}

/** أيقونة كل بطاقة بترتيب الموارد. البطاقة الثانية صورة صاحب التطبيق. */
private val ICONS = listOf(
    R.drawable.ic_cell_tower, 0, R.drawable.ic_check, R.drawable.ic_heart, R.drawable.ic_heart, R.drawable.ic_share,
    R.drawable.ic_cell_tower, R.drawable.ic_smartphone, R.drawable.ic_lock, R.drawable.ic_sim_card, R.drawable.ic_network_check, R.drawable.ic_bar_chart,
    R.drawable.ic_public, R.drawable.ic_autorenew, R.drawable.ic_alert, R.drawable.ic_wifi, R.drawable.ic_wifi, R.drawable.ic_share,
    R.drawable.ic_router, R.drawable.ic_settings, R.drawable.ic_lock, R.drawable.ic_device, R.drawable.ic_data_usage, R.drawable.ic_smartphone,
    R.drawable.ic_bar_chart, R.drawable.ic_swap_vert, R.drawable.ic_shield, R.drawable.ic_lock, R.drawable.ic_settings, R.drawable.ic_shield,
)
private const val OWNER_CARD = 1
private const val SUPPORT_CARD = 4

@Composable
fun CardsScreen(start: Int = 0, onSupport: () -> Unit, onDone: () -> Unit) {
    val titles = stringArrayResource(R.array.cards_titles)
    val texts = stringArrayResource(R.array.cards_texts)
    val pager = rememberPagerState(start) { titles.size }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == titles.lastIndex
    fun go(step: Int) {
        scope.launch { pager.animateScrollToPage(pager.currentPage + step) }
    }
    BackHandler { if (pager.currentPage > 0) go(-1) else onDone() }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(ltr("${pager.currentPage + 1} / ${titles.size}"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onDone) { Text(stringResource(R.string.cards_close)) }
            }
            LinearProgressIndicator({ (pager.currentPage + 1f) / titles.size }, Modifier.fillMaxWidth().padding(horizontal = 24.dp), drawStopIndicator = {})
            HorizontalPager(pager, Modifier.weight(1f).semantics { paneTitle = titles[pager.currentPage] }) { page ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp),
                    Arrangement.spacedBy(24.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                ) {
                    if (page == OWNER_CARD) Portrait() else Badge(ICONS[page])
                    Text(titles[page], Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                    Text(
                        texts[page], Modifier.widthIn(max = 480.dp), style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    )
                    if (page == SUPPORT_CARD) OutlinedButton(onSupport, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.support_page)) }
                }
            }
            MainButton(
                stringResource(if (last) R.string.cards_done else R.string.tour_next),
                Modifier.padding(horizontal = 24.dp, vertical = 16.dp).widthIn(max = 480.dp),
            ) { if (last) onDone() else go(1) }
        }
    }
}

@Composable
private fun Portrait() = Image(
    painterResource(R.drawable.owner), null, Modifier.size(144.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer), contentScale = ContentScale.Crop,
)

@Composable
private fun Line(text: String, big: Boolean = false) = Text(
    text, Modifier.fillMaxWidth(), style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
)

@Composable
private fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
            content()
        }
    }
}

@Composable
private fun Stack(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally, content)

@Composable
fun AboutScreen(onSupport: () -> Unit) = Stack {
    val links = LocalUriHandler.current
    val wide = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    fun open(url: String) = runCatching { links.openUri(url) }
    Portrait()
    Text(stringResource(R.string.owner_name), style = MaterialTheme.typography.headlineSmall)
    Text(stringResource(R.string.owner_role), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
    Line(stringResource(R.string.owner_bio))
    Panel(stringResource(R.string.mother_title)) {
        Line(stringResource(R.string.mother_text))
        Line(stringResource(R.string.mother_dua), big = true)
        Line(stringResource(R.string.mother_ask))
    }
    MainButton(stringResource(R.string.support), onClick = onSupport)
    OutlinedButton({ open(Owner.SITE) }, wide) { Text(stringResource(R.string.my_site)) }
    OutlinedButton({ open(Owner.LINKEDIN) }, wide) { Text(stringResource(R.string.linkedin)) }
    OutlinedButton({ open(Owner.FACEBOOK) }, wide) { Text(stringResource(R.string.facebook)) }
}

/** بريد أو رمز لاتيني مع زر نسخ. */
@Composable
private fun CopyLine(value: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    SelectionContainer { Text(value, style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr), textAlign = TextAlign.Center) }
    OutlinedButton({
        scope.launch { clipboard.setClipEntry(ClipData.newPlainText("", value).toClipEntry()) }
        copied = true
    }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(if (copied) R.string.copied else R.string.copy)) }
}

@Composable
fun SupportScreen() = Stack {
    val links = LocalUriHandler.current
    var amount by rememberSaveable { mutableIntStateOf(5) }
    val note = stringResource(R.string.donate_message)
    val receipt = stringResource(R.string.receipt_message, note, amount)
    Line(stringResource(R.string.support_free), big = true)
    Line(stringResource(R.string.support_why))
    Line(stringResource(R.string.mother_short), big = true)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Owner.AMOUNTS.forEachIndexed { i, value ->
            SegmentedButton(amount == value, { amount = value }, SegmentedButtonDefaults.itemShape(i, Owner.AMOUNTS.size), Modifier.heightIn(min = 52.dp), icon = {}) { Text(ltr("$value$")) }
        }
    }
    Panel(stringResource(R.string.inside_syria)) {
        Image(painterResource(R.drawable.shamcash), stringResource(R.string.sham_code), Modifier.widthIn(max = 240.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
        Text(Owner.SHAM_NAME, style = MaterialTheme.typography.titleMedium)
        CopyLine(Owner.SHAM_CODE)
    }
    Panel(stringResource(R.string.outside_syria)) {
        Line(stringResource(R.string.paypal_friend))
        CopyLine(Owner.PAYPAL)
        TextButton({ runCatching { links.openUri(Owner.PAYPAL_HOME) } }) { Text(stringResource(R.string.open_paypal)) }
    }
    Line(stringResource(R.string.donate_note, note))
    OutlinedButton({ runCatching { links.openUri("https://wa.me/${Owner.WHATSAPP}?text=${Uri.encode(receipt)}") } }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Text(stringResource(R.string.send_receipt))
    }
}

@Composable
fun PrivacyScreen() = Stack {
    Line(stringResource(R.string.privacy_none), big = true)
    Panel(stringResource(R.string.privacy_local_title)) { Line(stringResource(R.string.privacy_local)) }
    Panel(stringResource(R.string.privacy_out_title)) { Line(stringResource(R.string.privacy_out)) }
    Panel(stringResource(R.string.privacy_ask_title)) { Line(stringResource(R.string.privacy_ask)) }
    Line(stringResource(R.string.privacy_send))
}
