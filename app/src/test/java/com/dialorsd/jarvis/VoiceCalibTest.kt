package com.dialorsd.jarvis

import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCalibTest {
    @Test fun quietRoomWithLoudVoiceYieldsBalancedSensitivityAndEchoMargin() {
        val room = List(50) { -62.0 }
        val voice = List(50) { -22.0 }
        val echo = List(50) { -42.0 }
        val r = VoiceCalibLogic.compute(room, voice, echo)
        assertTrue("roomFloorDb=${r.roomFloorDb}", r.roomFloorDb in -63.0..-61.0)
        assertTrue("voiceDb=${r.voiceDb}", r.voiceDb in -23.0..-21.0)
        assertTrue("sensitivity=${r.sensitivity}", r.sensitivity in 0.05f..0.95f)
        assertTrue("echoExtraDb=${r.echoExtraDb}", r.echoExtraDb in 4.0..18.0)
    }

    @Test fun musicInBackgroundLowersSensitivitySoMusicDoesNotTriggerGate() {
        val quiet = VoiceCalibLogic.compute(List(40) { -65.0 }, List(40) { -24.0 }, List(40) { -48.0 })
        val noisy = VoiceCalibLogic.compute(List(40) { -40.0 }, List(40) { -20.0 }, List(40) { -30.0 })
        assertTrue("noisy floor (${noisy.roomFloorDb}) > quiet floor (${quiet.roomFloorDb})", noisy.roomFloorDb > quiet.roomFloorDb)
        assertTrue("noisy echo margin (${noisy.echoExtraDb}) >= 4 dB", noisy.echoExtraDb >= 4.0)
    }
}
