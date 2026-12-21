package com.joexblair.bosevolume.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioProfileTest {
    private suspend fun connect(fake: FakeSpeaker) = BoseSpeaker.connect(fake.host, "good-token", port = fake.port)

    private fun FakeSpeaker.posts() = received.filter {
        it["header"]!!.jsonObject["method"]!!.jsonPrimitive.content == "POST"
    }.map { it["header"]!!.jsonObject["resource"]!!.jsonPrimitive.content }

    @Test fun `reads sound settings like the Bose app's Audio page`() = runBlocking {
        FakeSpeaker().use { fake ->
            fake.tones["bass"] = -100; fake.tones["treble"] = 80
            val s = connect(fake).use { it.getSoundSettings() }
            assertEquals(ToneSetting(0, -100, 100, 10), s.tones[Tone.CENTER])
            assertEquals(-100, s.tones[Tone.BASS]!!.value)
            assertEquals(80, s.tones[Tone.TREBLE]!!.value)
            assertTrue(s.supportsDialogue)
            assertFalse(s.mode!!.isDialogue)
            assertEquals(AudioProfile("Now", 0, -100, 80, false), AudioProfile.from(s, "Now"))
        }
    }

    @Test fun `applies a profile, clamping and skipping unchanged values`() = runBlocking {
        FakeSpeaker().use { fake ->
            fake.tones["center"] = 20
            connect(fake).use { it.applyProfile(AudioProfile("TV", center = 20, bass = -250, treble = 30, dialogue = true)) }
            assertEquals(mapOf("center" to 20, "bass" to -100, "treble" to 30), fake.tones)
            assertEquals("DIALOG", fake.mode)
            assertEquals(listOf("/audio/bass", "/audio/treble", "/audio/mode"), fake.posts()) // center unchanged
        }
    }

    @Test fun `null fields are left alone and dialogue off picks NORMAL`() = runBlocking {
        FakeSpeaker().use { fake ->
            fake.mode = "DIALOG"; fake.tones["bass"] = 40
            connect(fake).use { it.applyProfile(AudioProfile("Music", center = null, bass = null, treble = 10, dialogue = false)) }
            assertEquals(40, fake.tones["bass"])
            assertEquals(10, fake.tones["treble"])
            assertEquals("NORMAL", fake.mode)
        }
    }

    @Test fun `tones the model lacks are skipped`() = runBlocking {
        FakeSpeaker().use { fake ->
            fake.tones.remove("center")
            fake.supportedModes = listOf("NORMAL")
            connect(fake).use { s ->
                assertNull(s.getTone(Tone.CENTER))
                assertFalse(s.getSoundSettings().supportsDialogue)
                s.applyProfile(AudioProfile("X", center = 30, bass = 10, treble = 0, dialogue = true))
            }
            assertEquals(10, fake.tones["bass"])
            assertEquals("NORMAL", fake.mode)
        }
    }

    @Test fun `profile json round trip`() {
        val p = AudioProfile("Movie night", center = 30, bass = null, treble = -20, dialogue = true)
        assertEquals(p, AudioProfile.fromJson(p.toJson()))
        assertNull(AudioProfile.fromJson("not json"))
    }
}
