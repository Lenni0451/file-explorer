package net.lenni0451.fileexplorer.ui.editor

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EditHistoryTest {
    @Test
    fun savingMakesItClean() {
        val history = EditHistory()
        history.record(0, "", "a")
        assertThat(history.isDirty).isTrue()
        history.markSaved()
        assertThat(history.isDirty).isFalse()
        history.undo()
        assertThat(history.isDirty).isTrue()
        history.redo()
        assertThat(history.isDirty).isFalse()
    }

    @Test
    fun typingDuringASlowSaveStaysDirty() {
        val history = EditHistory()
        history.record(0, "", "a")
        val savedRevision = history.revision
        // Typed while the save was still writing: merges into the same step.
        history.record(1, "", "b")
        history.markSaved(savedRevision)
        assertThat(history.isDirty).isTrue()
    }

    @Test
    fun saveWithoutEditsMeanwhileIsClean() {
        val history = EditHistory()
        history.record(0, "", "a")
        val savedRevision = history.revision
        history.markSaved(savedRevision)
        assertThat(history.isDirty).isFalse()
    }
}
