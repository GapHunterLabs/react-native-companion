package dev.gaphunter.reactnativecompanion.licensing

/**
 * The one place that decides whether Pro features may run. Fail-closed:
 * only an explicit `true` opens it. `null` (the platform's LicensingFacade
 * isn't initialized yet) and `false` both keep it closed, so a Pro feature
 * can never run because a license check was inconclusive.
 *
 * Every Pro control is always visible, marked "(Pro)", and asks here on
 * every use -- never once when the UI is built -- so buying a license takes
 * effect without reopening the tool window, and an expired one closes it.
 *
 * Everything this plugin did before the Pro tier existed stays free; only
 * features added with it are Pro.
 *
 * The check is injectable so the gating can be tested without an IDE; the
 * default reads the real license.
 */
object ProGate {
    @Volatile
    var licenseCheck: () -> Boolean? = { if (DevSandbox.isForced()) true else CheckLicense.isLicensed() }

    @Volatile
    var licenseRequest: (String) -> Unit = { CheckLicense.requestLicense(it) }

    fun isOpen(): Boolean = licenseCheck() == true

    /**
     * For a Pro control's action: true if it may run; otherwise opens the
     * license dialog with a message naming [feature] and returns false.
     */
    fun allow(feature: String): Boolean {
        if (isOpen()) return true
        licenseRequest("$feature is part of React Native Companion Pro. Everything else in the tool window stays free.")
        return false
    }

    /** The label of a Pro control: the plain name with a license, "(Pro)" without one. */
    fun label(name: String): String = if (isOpen()) name else "$name (Pro)"
}
