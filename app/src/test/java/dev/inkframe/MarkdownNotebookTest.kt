package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownNotebookTest {
    @Test fun extractsAndTogglesChecklistItemsPreservingDocument() {
        val doc = """
            ## Reading Plan
            - [ ] Finish Dune Messiah
            - [x] Export highlights
            Regular note line
        """.trimIndent()

        val tasks = MarkdownNoteTools.extractChecklist(doc)
        assertEquals(2, tasks.size)
        assertFalse(tasks[0].checked)
        assertEquals("Finish Dune Messiah", tasks[0].label)
        assertTrue(tasks[1].checked)

        val toggled = MarkdownNoteTools.toggleChecklistItem(doc, tasks[0].lineIndex)
        val after = MarkdownNoteTools.extractChecklist(toggled)
        assertTrue(after[0].checked)
        assertTrue(after[1].checked)
        assertTrue(toggled.contains("## Reading Plan"))
        assertTrue(toggled.contains("Regular note line"))

        val toggledBack = MarkdownNoteTools.toggleChecklistItem(toggled, tasks[1].lineIndex)
        assertFalse(MarkdownNoteTools.extractChecklist(toggledBack)[1].checked)
    }

    @Test fun countsWordsAndRendersPreviewHtml() {
        assertEquals(5, MarkdownNoteTools.wordCount("## Hello, **Inkframe** 2026! - [x] Done"))
        val html = MarkdownNoteTools.renderPreviewHtml("## Title\n- [x] Finished task\n**Bold** word")
        assertTrue(html.contains("<h2>Title</h2>"))
        assertTrue(html.contains("☑ Finished task"))
        assertTrue(html.contains("<strong>Bold</strong>"))
    }
}
