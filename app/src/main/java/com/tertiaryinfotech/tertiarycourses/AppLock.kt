package com.tertiaryinfotech.tertiarycourses

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * How long a sign-in lasts on this device before it must be confirmed again, with
 * fingerprint or face (when turned on) or a fresh email-code / password sign-in.
 * The server session itself lasts 60 days from the last use; these are shorter.
 */
enum class SessionLength(val key: String, val label: String, val millis: Long?) {
    ONE_DAY("1d", "1 day", 86_400_000L),
    THREE_DAYS("3d", "3 days", 3 * 86_400_000L),
    SEVEN_DAYS("7d", "7 days", 7 * 86_400_000L),
    THIRTY_DAYS("30d", "30 days", 30 * 86_400_000L),
    ALWAYS("always", "Ask every time", null);

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: THIRTY_DAYS
    }
}

/** The device's sign-in settings (kept on this device, not on the account). */
class AppLockPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(Settings.FILE, Context.MODE_PRIVATE)

    var length: SessionLength
        get() = SessionLength.of(prefs.getString("session_length", null))
        set(value) = prefs.edit { putString("session_length", value.key) }

    var biometrics: Boolean
        get() = prefs.getBoolean("biometric_unlock", false)
        set(value) = prefs.edit { putBoolean("biometric_unlock", value) }

    /** The one-time "Unlock with fingerprint or face?" offer after sign-in was shown. */
    var offered: Boolean
        get() = prefs.getBoolean("biometric_offered", false)
        set(value) = prefs.edit { putBoolean("biometric_offered", value) }

    /** When this person last signed in or unlocked the app (ms); 0 = never recorded. */
    private var lastAuth: Long
        get() = prefs.getLong("last_auth", 0L)
        set(value) = prefs.edit { putLong("last_auth", value) }

    fun markAuthenticated() { lastAuth = System.currentTimeMillis() }

    /**
     * True when the chosen period has passed since the last sign-in or unlock
     * ("Ask every time": always). A session from before this setting starts its period now.
     */
    fun periodExpired(): Boolean {
        val span = length.millis ?: return true
        if (lastAuth == 0L) { markAuthenticated(); return false }
        return System.currentTimeMillis() - lastAuth >= span
    }
}

object AppLock {
    const val NAME = "fingerprint or face"

    /** Fingerprint or face is set up on this phone. */
    fun hasBiometrics(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS

    /** Unlocking is possible: fingerprint or face, or the screen lock behind it. */
    fun canUnlock(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

    sealed interface Result {
        data object Success : Result
        data object Cancelled : Result
        data class Failed(val message: String) : Result
    }

    /**
     * Fingerprint or face, falling back to the screen lock (PIN, pattern or password).
     * `biometricsOnly` is used when turning the setting on, to prove it works.
     */
    suspend fun authenticate(activity: FragmentActivity, title: String, biometricsOnly: Boolean = false): Result {
        val allowed = if (biometricsOnly) BIOMETRIC_WEAK else BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        if (BiometricManager.from(activity).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) {
            return Result.Failed("Set up a fingerprint or face unlock in your phone's Settings > Security first.")
        }
        return suspendCancellableCoroutine { cont ->
            val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (cont.isActive) cont.resume(Result.Success)
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (!cont.isActive) return
                    val cancelled = errorCode in setOf(
                        BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                        BiometricPrompt.ERROR_CANCELED,
                    )
                    cont.resume(if (cancelled) Result.Cancelled else Result.Failed(errString.toString()))
                }
                // onAuthenticationFailed: one unrecognised try; the prompt stays open for another.
            })
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(Site.appName)
                .setAllowedAuthenticators(allowed)
                .apply { if (biometricsOnly) setNegativeButtonText("Cancel") }
                .build()
            prompt.authenticate(info)
            cont.invokeOnCancellation { prompt.cancelAuthentication() }
        }
    }
}

/** The activity behind a Compose context (MainActivity is a FragmentActivity). */
fun Context.fragmentActivity(): FragmentActivity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is FragmentActivity) return c
        c = c.baseContext
    }
    return null
}

/**
 * Shown over the app when the sign-in period has passed and fingerprint or face unlock is on.
 * It covers the tabs instead of replacing them, so a photo being taken in the camera app
 * (Class Photos) still arrives after unlocking.
 */
@Composable
fun LockScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val activity = context.fragmentActivity()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var tried by remember { mutableStateOf(false) }

    suspend fun unlock() {
        val act = activity ?: return
        busy = true
        error = null
        when (val r = AppLock.authenticate(act, "Unlock ${Site.appName}")) {
            AppLock.Result.Success -> vm.unlocked()
            AppLock.Result.Cancelled -> {}
            is AppLock.Result.Failed -> error = r.message
        }
        busy = false
    }

    // Ask straight away, once per lock, while the app is in front.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!tried && !busy) { tried = true; unlock() }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { tried = false }
    // Back leaves the app rather than reaching the screens underneath.
    BackHandler { activity?.moveTaskToBack(true) }

    Box(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Theme.page, Theme.accentSoft.compositeOver(Theme.page))))
            // Swallow touches so nothing underneath can be used.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .testTag("lockScreen")
    ) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                BrandBadge(64.dp)
                Spacer(Modifier.size(10.dp))
                Text(Site.appName, color = Theme.ink, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                Text(Site.siteName, color = Theme.secondaryText, fontSize = 15.sp)
            }
            val shape = RoundedCornerShape(22.dp)
            Column(
                Modifier.fillMaxWidth().background(Theme.card, shape).border(1.dp, Theme.cardBorder, shape).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AvatarView(vm.avatar, vm.learner?.fullName.orEmpty(), size = 72.dp)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        vm.learner?.let { "Welcome back, ${it.firstName}" } ?: "Welcome back",
                        color = Theme.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    )
                    Text("Unlock to continue.", color = Theme.secondaryText, fontSize = 15.sp)
                }
                PrimaryButton(
                    text = "Unlock",
                    icon = Icons.Filled.Fingerprint,
                    busy = busy,
                    modifier = Modifier.fillMaxWidth().testTag("unlock"),
                ) { scope.launch { unlock() } }
                error?.let {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Warning, null, tint = Theme.danger, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(it, color = Theme.danger, fontSize = 13.sp)
                    }
                }
                TextButton(onClick = { vm.signOut() }, enabled = !busy, modifier = Modifier.testTag("signInAnotherWay")) {
                    Text("Sign in another way", color = Theme.accent, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** Account (My Profile in the learner view) → Sign-in: fingerprint or face unlock and how long to stay signed in. */
@Composable
fun SignInSettingsCard(vm: AppViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }

    fun setBiometrics(on: Boolean) {
        message = null
        if (!on) { vm.changeBiometricUnlock(false); return }
        val act = context.fragmentActivity() ?: return
        scope.launch {
            when (val r = AppLock.authenticate(act, "Turn on ${AppLock.NAME} unlock", biometricsOnly = true)) {
                AppLock.Result.Success -> vm.changeBiometricUnlock(true)
                AppLock.Result.Cancelled -> {}
                is AppLock.Result.Failed -> message = r.message
            }
        }
    }

    SectionLabel("Sign-in", Modifier.padding(top = 10.dp, start = 4.dp))
    InfoCard(padding = 0.dp) {
        Row(
            Modifier.fillMaxWidth().clickable { setBiometrics(!vm.biometricUnlock) }.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Fingerprint, contentDescription = null, tint = Theme.accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Text("Unlock with ${AppLock.NAME}", fontSize = 16.sp, color = Theme.ink, modifier = Modifier.weight(1f))
            Switch(
                checked = vm.biometricUnlock, onCheckedChange = { setBiometrics(it) },
                colors = SwitchDefaults.colors(checkedTrackColor = Theme.brand, checkedThumbColor = Color.White),
                modifier = Modifier.testTag("biometricSwitch"),
            )
        }
        MenuDivider()
        Box {
            Row(
                Modifier.fillMaxWidth().clickable { menu = true }.padding(horizontal = 16.dp, vertical = 14.dp).testTag("sessionLength"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.History, contentDescription = null, tint = Theme.accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(14.dp))
                Text("Keep me signed in", fontSize = 16.sp, color = Theme.ink, modifier = Modifier.weight(1f))
                // The menu opens under the value it changes.
                Box {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(vm.sessionLength.label, fontSize = 15.sp, color = Theme.accent)
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = Theme.accent)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        SessionLength.entries.forEach { l ->
                            DropdownMenuItem(
                                text = { Text(l.label, fontWeight = if (l == vm.sessionLength) FontWeight.SemiBold else FontWeight.Normal) },
                                onClick = { vm.changeSessionLength(l); menu = false },
                            )
                        }
                    }
                }
            }
        }
        message?.let {
            MenuDivider()
            Text(it, fontSize = 13.sp, color = Theme.danger, modifier = Modifier.padding(16.dp))
        }
    }
    val len = vm.sessionLength
    Footnote(
        when {
            len.millis == null && vm.biometricUnlock ->
                "Fingerprint or face (or your screen lock) is asked every time you open the app. You can always sign in with your email code or password instead."
            len.millis == null ->
                "You sign in with your email code or password every time you open the app. Turn on ${AppLock.NAME} unlock to open it with a touch or a glance."
            vm.biometricUnlock ->
                "After ${len.label} the app asks for your fingerprint or face (or your screen lock). You can always sign in with your email code or password instead."
            else ->
                "After ${len.label} you sign in again with your email code or password. Turn on ${AppLock.NAME} unlock to open it with a touch or a glance instead."
        }
    )
}

/** Offered once after a sign-in on a phone with fingerprint or face set up. */
@Composable
fun BiometricOfferDialog(vm: AppViewModel) {
    if (!vm.offerBiometrics || vm.roleNotice != null) return
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { vm.answerBiometricOffer(false) },
        icon = { Icon(Icons.Filled.Lock, contentDescription = null, tint = Theme.accent) },
        title = { Text("Unlock with ${AppLock.NAME}?") },
        text = {
            Text("Open ${Site.appName} with your fingerprint or face instead of signing in again. You can change this and how long you stay signed in under ${if (vm.hasAccountTab) "Account" else "My Profile"} > Sign-in.")
        },
        confirmButton = {
            TextButton(onClick = {
                vm.answerBiometricOffer(false)   // shown once, whatever the answer
                val act = context.fragmentActivity() ?: return@TextButton
                // The activity's scope: closing this dialog must not cancel the prompt.
                act.lifecycleScope.launch {
                    if (AppLock.authenticate(act, "Turn on ${AppLock.NAME} unlock", biometricsOnly = true) == AppLock.Result.Success) {
                        vm.changeBiometricUnlock(true)
                    }
                }
            }) { Text("Turn On") }
        },
        dismissButton = { TextButton(onClick = { vm.answerBiometricOffer(false) }) { Text("Not Now") } },
    )
}
