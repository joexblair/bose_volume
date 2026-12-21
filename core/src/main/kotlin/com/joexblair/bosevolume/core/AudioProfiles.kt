package com.joexblair.bosevolume.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * The tone controls on the Bose Music app's Audio page.
 *
 * `GET /audio/<name>` returns `{"value": n, "properties": {"min", "max", "step"}}` and
 * `POST /audio/<name>` with `{"value": n}` changes it. Which ones exist depends on the model.
 */
enum class Tone(val resource: String, val label: String) {
    CENTER("/audio/center", "Center Channel"),
    BASS("/audio/bass", "Bass"),
    TREBLE("/audio/treble", "Treble"),
}

data class ToneSetting(val value: Int, val min: Int, val max: Int, val step: Int) {
    fun clamp(v: Int) = v.coerceIn(min, max)
}

/**
 * `/audio/mode`: `{"value": "<mode>", "properties": {"supportedValues": [...]}}`; Dialogue Mode is
 * one of these values. Bose doesn't document the names, so we pick the one containing "DIALOG".
 */
data class AudioMode(val value: String, val supported: List<String>) {
    val dialogueValue: String? get() = supported.firstOrNull { it.contains("DIALOG", ignoreCase = true) }
    val normalValue: String?
        get() = supported.firstOrNull { it.equals("NORMAL", ignoreCase = true) }
            ?: supported.firstOrNull { it != dialogueValue }
    val isDialogue: Boolean get() = value == dialogueValue
}

/** Current sound settings, for showing ranges in the editor and for "copy from speaker". */
data class SoundSettings(val tones: Map<Tone, ToneSetting>, val mode: AudioMode?) {
    val supportsDialogue: Boolean get() = mode?.dialogueValue != null && mode.normalValue != null
}

/** A saved set of sound settings. A null field is left alone when the profile is applied. */
data class AudioProfile(
    val name: String,
    val center: Int? = 0,
    val bass: Int? = 0,
    val treble: Int? = 0,
    val dialogue: Boolean? = false,
) {
    fun tone(t: Tone): Int? = when (t) {
        Tone.CENTER -> center
        Tone.BASS -> bass
        Tone.TREBLE -> treble
    }

    fun withTone(t: Tone, v: Int?): AudioProfile = when (t) {
        Tone.CENTER -> copy(center = v)
        Tone.BASS -> copy(bass = v)
        Tone.TREBLE -> copy(treble = v)
    }

    fun toJson(): String = buildJsonObject {
        put("name", name)
        center?.let { put("center", it) }
        bass?.let { put("bass", it) }
        treble?.let { put("treble", it) }
        dialogue?.let { put("dialogue", it) }
    }.toString()

    companion object {
        fun fromJson(text: String): AudioProfile? = runCatching {
            val o = Json.parseToJsonElement(text).jsonObject
            AudioProfile(
                name = o["name"]?.jsonPrimitive?.contentOrNull ?: "",
                center = o["center"]?.jsonPrimitive?.intOrNull,
                bass = o["bass"]?.jsonPrimitive?.intOrNull,
                treble = o["treble"]?.jsonPrimitive?.intOrNull,
                dialogue = o["dialogue"]?.jsonPrimitive?.booleanOrNull,
            )
        }.getOrNull()

        /** Settings the speaker has right now, as a profile called [name]. */
        fun from(settings: SoundSettings, name: String) = AudioProfile(
            name = name,
            center = settings.tones[Tone.CENTER]?.value,
            bass = settings.tones[Tone.BASS]?.value,
            treble = settings.tones[Tone.TREBLE]?.value,
            dialogue = if (settings.supportsDialogue) settings.mode!!.isDialogue else null,
        )
    }
}

/** A tone setting, or null if this model doesn't have it. */
suspend fun BoseSpeaker.getTone(tone: Tone): ToneSetting? {
    val body = try {
        request(tone.resource)
    } catch (e: BoseRequestException) {
        if (e.status == 401) throw e
        return null
    }
    val value = body["value"]?.jsonPrimitive?.intOrNull ?: return null
    val props = body["properties"] as? JsonObject
    return ToneSetting(
        value = value,
        min = props?.get("min")?.jsonPrimitive?.intOrNull ?: -100,
        max = props?.get("max")?.jsonPrimitive?.intOrNull ?: 100,
        step = (props?.get("step")?.jsonPrimitive?.intOrNull ?: 10).coerceAtLeast(1),
    )
}

suspend fun BoseSpeaker.setTone(tone: Tone, value: Int) {
    request(tone.resource, "POST", buildJsonObject { put("value", value) })
}

/** The audio mode, or null if this model doesn't have it. */
suspend fun BoseSpeaker.getAudioMode(): AudioMode? {
    val body = try {
        request("/audio/mode")
    } catch (e: BoseRequestException) {
        if (e.status == 401) throw e
        return null
    }
    val value = body["value"]?.jsonPrimitive?.contentOrNull ?: return null
    val supported = (body["properties"] as? JsonObject)?.get("supportedValues")
        ?.let { runCatching { it.jsonArray.mapNotNull { v -> (v as? JsonPrimitive)?.contentOrNull } }.getOrNull() }
        .orEmpty()
    return AudioMode(value, supported)
}

suspend fun BoseSpeaker.setAudioMode(value: String) {
    request("/audio/mode", "POST", buildJsonObject { put("value", value) })
}

suspend fun BoseSpeaker.getSoundSettings(): SoundSettings =
    SoundSettings(Tone.entries.mapNotNull { t -> getTone(t)?.let { t to it } }.toMap(), getAudioMode())

/**
 * Apply [profile]: each tone the profile sets and the speaker has is clamped to the speaker's range
 * and sent only if it differs; Dialogue Mode likewise.
 */
suspend fun BoseSpeaker.applyProfile(profile: AudioProfile) {
    for (tone in Tone.entries) {
        val want = profile.tone(tone) ?: continue
        val current = getTone(tone) ?: continue
        val target = current.clamp(want)
        if (target != current.value) setTone(tone, target)
    }
    val dialogue = profile.dialogue ?: return
    val mode = getAudioMode() ?: return
    val target = (if (dialogue) mode.dialogueValue else mode.normalValue) ?: return
    if (target != mode.value) setAudioMode(target)
}
