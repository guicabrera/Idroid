package com.idroid.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private sealed interface Block {
    data class Heading(val level: Int, val text: String) : Block
    data class Para(val text: String) : Block
    data class Code(val text: String) : Block
    data class Item(val marker: String, val indent: Int, val text: String) : Block
    data class Quote(val text: String) : Block
    data class Table(val header: List<String>, val rows: List<List<String>>) : Block
    data object Rule : Block
}

private val headingRe = Regex("^(#{1,6})\\s+(.*)$")
private val itemRe = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)$")
private val ruleRe = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
private val sepCellRe = Regex("^:?-{1,}:?$")

private fun splitRow(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith("|")) s = s.drop(1)
    if (s.endsWith("|") && !s.endsWith("\\|")) s = s.dropLast(1)
    return s.split(Regex("(?<!\\\\)\\|")).map { it.replace("\\|", "|").trim() }
}

private fun isSeparator(line: String): Boolean {
    if (!line.contains('-') || !line.contains('|')) return false
    val cells = splitRow(line)
    return cells.isNotEmpty() && cells.all { sepCellRe.matches(it) }
}

private fun parseBlocks(src: String): List<Block> {
    val lines = src.replace("\r\n", "\n").split('\n')
    val out = mutableListOf<Block>()
    val para = StringBuilder()
    fun flush() { if (para.isNotBlank()) out += Block.Para(para.toString().trim()); para.clear() }
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val t = line.trim()
        when {
            t.startsWith("```") || t.startsWith("~~~") -> {
                flush()
                val fence = t.take(3)
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith(fence)) { code.append(lines[i]).append('\n'); i++ }
                out += Block.Code(code.toString().trimEnd('\n'))
            }
            t.isEmpty() -> flush()
            headingRe.matches(t) -> { flush(); headingRe.find(t)!!.let { out += Block.Heading(it.groupValues[1].length, it.groupValues[2].trimEnd('#', ' ')) } }
            ruleRe.matches(line) -> { flush(); out += Block.Rule }
            t.contains('|') && i + 1 < lines.size && isSeparator(lines[i + 1]) -> {
                flush()
                val header = splitRow(t)
                val rows = mutableListOf<List<String>>()
                i += 2
                while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) { rows += splitRow(lines[i]); i++ }
                i--
                out += Block.Table(header, rows)
            }
            itemRe.matches(line) -> {
                flush()
                val m = itemRe.find(line)!!
                out += Block.Item(m.groupValues[2].let { if (it[0].isDigit()) it else "•" }, m.groupValues[1].length, m.groupValues[3])
            }
            t.startsWith(">") -> { flush(); out += Block.Quote(t.trimStart('>').trim()) }
            else -> { if (para.isNotEmpty()) para.append('\n'); para.append(t) }
        }
        i++
    }
    flush()
    return out
}

private val inlineRe = Regex(
    "`([^`]+)`" +                              // 1 code
        "|\\[\\[([^\\]]+)]]" +                 // 2 wikilink
        "|\\[([^\\]]+)]\\(([^)\\s]+)[^)]*\\)" + // 3,4 link
        "|\\*\\*(.+?)\\*\\*|__(.+?)__" +        // 5,6 bold
        "|~~(.+?)~~" +                          // 7 strike
        "|(?<![\\w*])\\*([^*\\s][^*]*?)\\*(?![\\w*])|(?<![\\w_])_([^_\\s][^_]*?)_(?![\\w_])", // 8,9 italic
)

private fun inline(text: String, codeBg: androidx.compose.ui.graphics.Color, linkColor: androidx.compose.ui.graphics.Color): AnnotatedString =
    buildAnnotatedString { appendInline(text, codeBg, linkColor) }

private fun AnnotatedString.Builder.appendInline(text: String, codeBg: androidx.compose.ui.graphics.Color, linkColor: androidx.compose.ui.graphics.Color) {
    var pos = 0
    for (m in inlineRe.findAll(text)) {
        if (m.range.first > pos) append(text.substring(pos, m.range.first))
        val g = m.groupValues
        when {
            m.groups[1] != null -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 13.sp)) { append(g[1]) }
            m.groups[2] != null -> append(g[2].substringBefore('|').let { if (g[2].contains('|')) g[2].substringAfter('|') else it })
            m.groups[3] != null -> {
                val style = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                if (g[4].startsWith("http")) withLink(LinkAnnotation.Url(g[4], style)) { appendInline(g[3], codeBg, linkColor) }
                else withStyle(SpanStyle(color = linkColor)) { appendInline(g[3], codeBg, linkColor) }
            }
            m.groups[5] != null || m.groups[6] != null -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendInline(g[5].ifEmpty { g[6] }, codeBg, linkColor) }
            m.groups[7] != null -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(g[7]) }
            else -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { appendInline(g[8].ifEmpty { g[9] }, codeBg, linkColor) }
        }
        pos = m.range.last + 1
    }
    if (pos < text.length) append(text.substring(pos))
}

/** Renderiza Markdown (títulos, ênfase, código, listas, links, tabelas) para as bolhas do assistente. */
@Composable
fun MarkdownText(source: String, modifier: Modifier = Modifier) {
    val blocks = remember(source) { parseBlocks(source) }
    val codeBg = MaterialTheme.colorScheme.surfaceVariant
    val link = MaterialTheme.colorScheme.primary
    val body = MaterialTheme.typography.bodyMedium
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { b ->
            when (b) {
                is Block.Heading -> Text(
                    inline(b.text, codeBg, link),
                    style = when (b.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        else -> MaterialTheme.typography.titleSmall
                    }.copy(fontWeight = FontWeight.Bold),
                )
                is Block.Para -> Text(inline(b.text, codeBg, link), style = body)
                is Block.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().background(link))
                    Text(inline(b.text, codeBg, link), style = body, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
                }
                is Block.Item -> Row(Modifier.padding(start = (b.indent * 6).dp)) {
                    Text(b.marker, style = body, modifier = Modifier.widthIn(min = 18.dp))
                    Text(inline(b.text, codeBg, link), style = body)
                }
                is Block.Code -> Box(Modifier.fillMaxWidth().background(codeBg, androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).horizontalScroll(rememberScrollState()).padding(8.dp)) {
                    Text(b.text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, softWrap = false)
                }
                is Block.Rule -> Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                is Block.Table -> MarkdownTable(b, codeBg, link)
            }
        }
    }
}

@Composable
private fun MarkdownTable(t: Block.Table, codeBg: androidx.compose.ui.graphics.Color, link: androidx.compose.ui.graphics.Color) {
    val border = MaterialTheme.colorScheme.outlineVariant
    val cols = maxOf(t.header.size, t.rows.maxOfOrNull { it.size } ?: 0)
    Column(Modifier.horizontalScroll(rememberScrollState()).border(1.dp, border)) {
        (listOf(t.header) + t.rows).forEachIndexed { r, row ->
            Row(
                Modifier.height(IntrinsicSize.Min).let { if (r == 0) it.background(MaterialTheme.colorScheme.surfaceVariant) else it },
            ) {
                for (c in 0 until cols) {
                    Text(
                        inline(row.getOrElse(c) { "" }, codeBg, link),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (r == 0) FontWeight.Bold else null,
                        modifier = Modifier.widthIn(min = 72.dp, max = 220.dp).border(0.5.dp, border).padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}
