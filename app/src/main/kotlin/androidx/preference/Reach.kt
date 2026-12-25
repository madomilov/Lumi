// Two things that Android's settings page uses and keeps to its own package. Lumi draws that page itself, so it needs them too.
package androidx.preference

/** What a plugin does to the text field before it's shown, such as making it a password field. */
internal fun EditTextPreference.fieldSetup(): EditTextPreference.OnBindEditTextListener? = getOnBindEditTextListener()

/** Calls [changed] whenever anything about this setting changes, no matter who changes it. */
internal fun Preference.onAnyChange(changed: () -> Unit) = setOnPreferenceChangeInternalListener(object : Preference.OnPreferenceChangeInternalListener {
    override fun onPreferenceChange(preference: Preference) = changed()
    override fun onPreferenceHierarchyChange(preference: Preference) = changed()
    override fun onPreferenceVisibilityChange(preference: Preference) = changed()
})
