package com.joexblair.bosevolume

import android.graphics.Typeface
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.joexblair.bosevolume.core.AudioProfile
import com.joexblair.bosevolume.core.SoundSettings
import com.joexblair.bosevolume.core.Tone
import com.joexblair.bosevolume.core.ToneSetting
import kotlinx.coroutines.launch

/**
 * The "Audio profiles" part of the settings screen: one card per profile, laid out like the Audio
 * page of the Bose Music app (Center Channel / Bass / Treble steppers and a Dialogue Mode switch),
 * with "Copy from speaker" and "Apply now".
 */
class ProfilesSection(
    private val activity: ComponentActivity,
    private val container: LinearLayout,
    private val status: TextView,
) {
    /** What the speaker supports, once read. Until then assume the usual -100..100, step 10. */
    private var speaker: SoundSettings? = null
    private val cards = List(Bose.PROFILE_COUNT) { Card(it) }

    init {
        cards.forEach { container.addView(it.root) }
    }

    /** Read ranges and supported controls from the speaker (call when the screen opens). */
    fun loadFromSpeaker() {
        activity.lifecycleScope.launch {
            try {
                speaker = Bose.command(activity) { it.soundSettings() }
                cards.forEach { it.bind() }
            } catch (_: Exception) {
                // Offline or not set up yet: keep the defaults; Apply/Copy will report the error.
            }
        }
    }

    private fun range(tone: Tone): ToneSetting = speaker?.tones?.get(tone) ?: ToneSetting(0, -100, 100, 10)

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    private inner class Card(private val index: Int) {
        private var profile = Bose.profile(activity, index)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(12))
        }
        private val name = EditText(activity).apply {
            hint = activity.getString(R.string.profile_name_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            filters = arrayOf(InputFilter.LengthFilter(8))
            setSingleLine()
        }
        private val toneRows = Tone.entries.associateWith { ToneRow(it) }
        private val dialogue = Switch(activity).apply { text = activity.getString(R.string.dialogue_mode) }

        init {
            root.addView(TextView(activity).apply {
                text = activity.getString(R.string.profile_title, index + 1)
                setTypeface(typeface, Typeface.BOLD)
            })
            root.addView(name)
            toneRows.values.forEach { root.addView(it.root) }
            root.addView(dialogue)
            root.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(button(R.string.copy_from_speaker) { copyFromSpeaker() })
                addView(button(R.string.apply_now) { apply() })
            })

            name.setText(profile.name)
            name.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    save(profile.copy(name = s?.toString()?.trim().orEmpty()))
                }
            })
            dialogue.setOnCheckedChangeListener { _, checked ->
                if ((profile.dialogue == true) != checked) save(profile.copy(dialogue = checked))
            }
            bind()
        }

        fun bind() {
            toneRows.values.forEach { it.bind() }
            val supported = speaker?.supportsDialogue ?: true
            dialogue.visibility = if (supported) View.VISIBLE else View.GONE
            dialogue.isChecked = profile.dialogue == true
        }

        private fun save(p: AudioProfile) {
            profile = p
            Bose.setProfile(activity, index, p)
            VolumeWidgetProvider.redraw(activity)
        }

        private fun copyFromSpeaker() = run(R.string.reading) {
            val settings = Bose.command(activity) { it.soundSettings() }
            speaker = settings
            save(AudioProfile.from(settings, profile.name))
            bind()
            activity.getString(R.string.copied, profile.name)
        }

        private fun apply() = run(R.string.applying) {
            val p = profile
            Bose.command(activity) { it.applyProfile(p) }
            Bose.setActiveProfile(activity, index)
            VolumeWidgetProvider.redraw(activity)
            activity.getString(R.string.applied, p.name)
        }

        private fun run(busy: Int, block: suspend () -> String) {
            status.text = activity.getString(busy)
            activity.lifecycleScope.launch {
                status.text = try {
                    block()
                } catch (e: Exception) {
                    e.message ?: e.javaClass.simpleName
                }
            }
        }

        private fun button(label: Int, onClick: () -> Unit) = Button(activity).apply {
            text = activity.getString(label)
            isAllCaps = false
            setOnClickListener { onClick() }
        }

        /** −  value  +  with the label underneath, like the Bose app. */
        private inner class ToneRow(private val tone: Tone) {
            private val value = TextView(activity).apply {
                textSize = 28f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
            }
            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(Button(activity).apply { text = "−"; setOnClickListener { change(-1) } })
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    addView(value)
                    addView(TextView(activity).apply { text = tone.label; gravity = Gravity.CENTER })
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(Button(activity).apply { text = "+"; setOnClickListener { change(+1) } })
            }

            fun bind() {
                val known = speaker
                root.visibility = if (known == null || tone in known.tones) View.VISIBLE else View.GONE
                value.text = profile.tone(tone)?.toString() ?: "–"
            }

            private fun change(direction: Int) {
                val r = range(tone)
                val next = r.clamp((profile.tone(tone) ?: 0) + direction * r.step)
                save(profile.withTone(tone, next))
                bind()
            }
        }
    }
}
