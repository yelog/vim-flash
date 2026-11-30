package com.github.yelog.vimflash

import com.intellij.ide.IdeEventQueue
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.actionSystem.TypedAction
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.UIUtil
import com.intellij.util.xmlb.XmlSerializerUtil
import org.yelog.ideavim.flash.JumpHandler
import org.yelog.ideavim.flash.MarksCanvas
import org.yelog.ideavim.flash.Mode
import org.yelog.ideavim.flash.UserConfig
import java.awt.Component
import java.awt.DefaultKeyboardFocusManager
import java.awt.KeyboardFocusManager
import java.awt.event.KeyEvent
import javax.swing.JTextField

class SearchSessionTest : BasePlatformTestCase() {
    private lateinit var config: UserConfig.DataBean
    private val originalConfig = UserConfig.DataBean()
    private lateinit var dataContext: DataContext

    override fun setUp() {
        super.setUp()
        config = UserConfig.getDataBean()
        XmlSerializerUtil.copyBean(config, originalConfig)
        config.characters = "ab"
        config.searchAcrossSplits = false
        config.autoJumpWhenSingle = false
        config.enterConfirmsNearestMatch = true
        config.vimModeTimeoutMillis = -1
        myFixture.configureByText(PlainTextFileType.INSTANCE, "_a _a")
        dataContext = SimpleDataContext.builder()
            .add(CommonDataKeys.EDITOR, myFixture.editor)
            .add(CommonDataKeys.PROJECT, project)
            .build()
    }

    override fun tearDown() {
        try {
            myFixture.performEditorAction(IdeActions.ACTION_EDITOR_ESCAPE)
            XmlSerializerUtil.copyBean(originalConfig, config)
        } finally {
            super.tearDown()
        }
    }

    private fun start(mode: Mode) {
        JumpHandler.start(mode, AnActionEvent.createFromDataContext("test", null, dataContext))
    }

    private fun type(character: Char) {
        TypedAction.getInstance().rawHandler.execute(myFixture.editor, character, dataContext)
    }

    // A later dispatcher stands in for a competing shortcut. The fixture has no native focus owner.
    private fun flashConsumesPress(
        key: Int,
        focus: Component = myFixture.editor.contentComponent,
        modifiers: Int = 0,
        id: Int = KeyEvent.KEY_PRESSED,
    ): Boolean {
        val event = KeyEvent(focus, id, System.currentTimeMillis(), modifiers, key, KeyEvent.CHAR_UNDEFINED)
        val queue = IdeEventQueue.getInstance()
        var reachedShortcut = false
        val shortcut = IdeEventQueue.EventDispatcher {
            if (it !== event) return@EventDispatcher false
            reachedShortcut = true
            true
        }
        val previous = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        queue.addDispatcher(shortcut, null)
        try {
            KeyboardFocusManager.setCurrentKeyboardFocusManager(object : DefaultKeyboardFocusManager() {
                override fun getFocusOwner(): Component = focus
            })
            queue.dispatchEvent(event)
        } finally {
            KeyboardFocusManager.setCurrentKeyboardFocusManager(previous)
            queue.removeDispatcher(shortcut)
        }
        assertEquals("Only Flash should consume this event", !reachedShortcut, event.isConsumed)
        return !reachedShortcut
    }

    fun testCancelKeysPrecedeCompetingShortcutAndPreserveSelection() {
        config.enterConfirmsNearestMatch = false
        val editor = myFixture.editor
        val original = TypedAction.getInstance().rawHandler
        editor.caretModel.moveToOffset(2)
        editor.selectionModel.setSelection(1, 3)
        for (key in listOf(KeyEvent.VK_ESCAPE, KeyEvent.VK_BACK_SPACE)) {
            start(Mode.SEARCH)
            type('_')
            assertTrue(editor.contentComponent.components.any { it is MarksCanvas })

            assertTrue(KeyEvent.getKeyText(key), flashConsumesPress(key))
            assertSame(original, TypedAction.getInstance().rawHandler)
            assertFalse(editor.contentComponent.components.any { it is MarksCanvas })
            assertEquals(2, editor.caretModel.offset)
            assertEquals(1, editor.selectionModel.selectionStart)
            assertEquals(3, editor.selectionModel.selectionEnd)
            assertEquals("_a _a", editor.document.text)
            assertFalse(flashConsumesPress(key))
        }
    }

    fun testCancelDispatcherIgnoresOtherFocusModifiersAndReleases() {
        start(Mode.SEARCH)
        assertFalse(flashConsumesPress(KeyEvent.VK_ESCAPE, JTextField()))
        assertFalse(flashConsumesPress(KeyEvent.VK_BACK_SPACE, modifiers = KeyEvent.CTRL_DOWN_MASK))
        assertFalse(flashConsumesPress(KeyEvent.VK_ESCAPE, id = KeyEvent.KEY_RELEASED))
        assertFalse(flashConsumesPress(KeyEvent.VK_DELETE))
        assertSame(JumpHandler, TypedAction.getInstance().rawHandler)
        assertTrue(flashConsumesPress(KeyEvent.VK_ESCAPE))
    }

    fun testOtherEditorKeepsItsActionsAndReleasingFlashEditorEndsSession() {
        val factory = EditorFactory.getInstance()
        val flashEditor = factory.createEditor(factory.createDocument("flash"), project)
        val original = TypedAction.getInstance().rawHandler
        try {
            val context = SimpleDataContext.getSimpleContext(CommonDataKeys.EDITOR, flashEditor, dataContext)
            JumpHandler.start(Mode.SEARCH, AnActionEvent.createFromDataContext("test", null, context))

            val other = myFixture.editor
            other.selectionModel.setSelection(0, 2)
            myFixture.performEditorAction(IdeActions.ACTION_EDITOR_ESCAPE)
            assertFalse(other.selectionModel.hasSelection())
            other.caretModel.moveToOffset(2)
            myFixture.performEditorAction(IdeActions.ACTION_EDITOR_BACKSPACE)
            assertEquals("_ _a", other.document.text)
            assertSame(JumpHandler, TypedAction.getInstance().rawHandler)
        } finally {
            factory.releaseEditor(flashEditor)
        }
        assertSame(original, TypedAction.getInstance().rawHandler)
    }

    fun testEnterSelectsNearestMatchWithoutLabelsAndRemovesCanvas() {
        myFixture.editor.caretModel.moveToOffset(4)
        start(Mode.SEARCH)
        UIUtil.dispatchAllInvocationEvents()
        type('_')

        assertEquals(4, myFixture.editor.caretModel.offset)
        assertTrue(myFixture.editor.contentComponent.components.any { it is MarksCanvas })
        myFixture.performEditorAction(IdeActions.ACTION_EDITOR_ENTER)
        assertEquals(3, myFixture.editor.caretModel.offset)
        assertEquals("_a _a", myFixture.editor.document.text)
        assertFalse(myFixture.editor.contentComponent.components.any { it is MarksCanvas })
        assertFalse(TypedAction.getInstance().rawHandler === JumpHandler)
    }

    fun testVimFindKeepsItsOwnHighlightersWithoutSearchCanvas() {
        myFixture.editor.caretModel.moveToOffset(0)
        start(Mode.VIM_F)
        type('a')

        assertEquals(1, myFixture.editor.caretModel.offset)
        assertTrue(myFixture.editor.markupModel.allHighlighters.isNotEmpty())
        assertFalse(myFixture.editor.contentComponent.components.any { it is MarksCanvas })
        type('f')
        assertEquals(4, myFixture.editor.caretModel.offset)
        assertFalse(myFixture.editor.contentComponent.components.any { it is MarksCanvas })
        myFixture.performEditorAction(IdeActions.ACTION_EDITOR_ESCAPE)
        assertFalse(TypedAction.getInstance().rawHandler === JumpHandler)
    }
}
