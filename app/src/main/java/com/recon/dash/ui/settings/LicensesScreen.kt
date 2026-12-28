package com.recon.dash.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.recon.dash.R
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.TextSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The texts copied from the root of the repository by the legalTexts task, in reading order, and the title over each. */
internal val LEGAL_TEXTS = listOf(
    "legal/NOTICE.txt" to null, // the page's own title is enough
    "legal/LICENSE.txt" to "GNU Affero General Public License 3.0",
    "legal/Apache-2.0.txt" to "Apache License 2.0",
    "legal/OFL-1.1.txt" to "SIL Open Font License 1.1",
)

internal data class LegalBlock(val text: String, val isTitle: Boolean = false)

/** The full notice and license texts one after the other, in their original English. */
@Composable
internal fun LicensesScreen(onBack: () -> Unit) {
    val assets = LocalContext.current.assets
    val blocks by produceState(emptyList<LegalBlock>()) {
        value = withContext(Dispatchers.IO) {
            LEGAL_TEXTS.flatMap { (file, title) ->
                listOfNotNull(title?.let { LegalBlock(it, isTitle = true) }) +
                    legalBlocks(assets.open(file).bufferedReader().use { it.readText() })
            }
        }
    }
    Column(Modifier.fillMaxSize().background(DarkBackground).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.padding(horizontal = Space.xl)) {
            Spacer(Modifier.height(Space.l))
            BackTitle(stringResource(R.string.about_licenses_link), onBack)
            Spacer(Modifier.height(Space.m))
        }
        LazyColumn(contentPadding = PaddingValues(start = Space.xl, end = Space.xl, bottom = Space.xxxl)) {
            items(blocks) {
                if (it.isTitle) {
                    Text(
                        it.text, color = OnSurface, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = Space.l, bottom = Space.xs),
                    )
                } else {
                    Text(
                        it.text, color = OnSurface.copy(alpha = 0.65f), fontSize = TextSize.small, lineHeight = 19.sp,
                        modifier = Modifier.padding(bottom = Space.xs),
                    )
                }
            }
        }
    }
}

/**
 * Paragraphs of a text wrapped at about 78 columns, without its line breaks so it fits a phone. A line
 * is joined to the one before only when that one is long: lists and addresses keep their lines. A line
 * between two rules of "=" is a title.
 */
internal fun legalBlocks(text: String): List<LegalBlock> {
    val out = ArrayList<LegalBlock>()
    val paragraph = StringBuilder()
    var last = 0
    var ruled = false // the paragraph started right under a rule of "="
    fun close(isTitle: Boolean = false) {
        if (paragraph.isNotEmpty()) out += LegalBlock(paragraph.toString(), isTitle)
        paragraph.clear()
    }
    for (raw in text.lineSequence()) {
        val line = raw.trim()
        if (line.isEmpty()) { close(); ruled = false; continue }
        if (line.all { it == '=' }) { close(isTitle = ruled); ruled = true; continue }
        if (line.all { it == '-' }) { close(); ruled = false; continue }
        if (paragraph.isNotEmpty()) {
            // Long, or only short because the next word (an address, say) didn't fit.
            val wrapped = last >= WRAPPED || last + line.substringBefore(' ').length >= COLUMNS
            val listItem = line.startsWith("- ") || line.startsWith("* ")
            paragraph.append(if (wrapped && !listItem) ' ' else '\n')
        }
        paragraph.append(line)
        last = raw.trimEnd().length
    }
    close()
    return out
}

private const val WRAPPED = 56
private const val COLUMNS = 74
