package com.dialorsd.jarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRouterTest {
    @Test fun matchesYoutubeMusicMediaCommandsInEnglishAndUkrainian() {
        assertEquals(LocalCommand.Media(LocalCommand.MediaAction.PAUSE), LocalRouterLogic.match("Pause music"))
        assertEquals(LocalCommand.Media(LocalCommand.MediaAction.PAUSE), LocalRouterLogic.match("Пауза"))
        assertEquals(LocalCommand.Media(LocalCommand.MediaAction.NEXT), LocalRouterLogic.match("Next track!"))
        assertEquals(LocalCommand.Media(LocalCommand.MediaAction.NEXT), LocalRouterLogic.match("Наступний трек"))
        assertEquals(LocalCommand.Media(LocalCommand.MediaAction.VOL_UP), LocalRouterLogic.match("Volume up"))
        assertEquals(LocalCommand.Media(LocalCommand.MediaAction.VOL_DOWN), LocalRouterLogic.match("Тихіше"))
    }

    @Test fun matchesQuickTimersBrainDumpsAndPlanDone() {
        assertEquals(LocalCommand.QuickTimer(300, "pasta"), LocalRouterLogic.match("Set a timer for 5 minutes pasta"))
        assertEquals(LocalCommand.QuickTimer(600, ""), LocalRouterLogic.match("таймер на 10 хвилин"))
        assertEquals(LocalCommand.BrainDumpCmd("idea", "add dark mode toggle"), LocalRouterLogic.match("Idea: add dark mode toggle"))
        assertEquals(LocalCommand.BrainDumpCmd("thought", "перенести тренування на ранок"), LocalRouterLogic.match("Думка: перенести тренування на ранок"))
        assertEquals(LocalCommand.MarkPlanDone("training"), LocalRouterLogic.match("Finished my training"))
        assertEquals(LocalCommand.MarkPlanDone("тренування"), LocalRouterLogic.match("Виконав тренування"))
    }

    @Test fun wakeWordExtractsInlineCommand() {
        assertEquals("", WakeWordLogic.extractCommand("Hey Jarvis!"))
        assertEquals("pause music", WakeWordLogic.extractCommand("Hey Jarvis, pause music"))
        assertEquals("пауза", WakeWordLogic.extractCommand("Джарвіс, пауза"))
        assertNull(WakeWordLogic.extractCommand("What is the weather tomorrow?"))
    }

    @Test fun normalQuestionsFallThroughToLlm() {
        assertNull(LocalRouterLogic.match("Plan my training and studying around my 3pm meeting tomorrow"))
        assertTrue(LocalRouterLogic.match("What time is it?") is LocalCommand.CheckTime)
    }
}
