package com.deb.pulse.ui.profile

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.score.Sex
import com.deb.pulse.train.data.Account
import com.deb.pulse.train.data.AccountMode
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.PulseSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * v1.3.2 Profile (Deb 1 Nov #9): name, age, sex, bodyweight, height and Injuries moved out of Settings into a
 * Profile screen opened from an avatar (initials, or the Google photo when signed in) in the top bar of every main
 * tab. Settings keeps a "Profile" row pointing here. The data model is unchanged (Account, settings profile,
 * ProfileBody height, Pinboard injuries).
 */
object ProfileRoutes {
    const val PROFILE = "profile"
    /** Old / alternative names that open the same screen (intent extra "pulse_route", search, older hints). */
    val ALIASES = setOf("settings:profile", "settings:account", "injuries", "settings:injuries")
    fun isProfile(r: String) = r == PROFILE || r in ALIASES
}

/** Initials for the avatar (pure, unit-tested): first + last word of the name, else the email's first letter, else "?". */
object ProfileInitials {
    fun of(name: String?, email: String? = null): String {
        val words = name.orEmpty().trim().split(Regex("\\s+")).filter { w -> w.firstOrNull()?.isLetterOrDigit() == true }
        return when {
            words.size >= 2 -> "${words.first().first()}${words.last().first()}".uppercase()
            words.size == 1 -> words.first().take(1).uppercase()
            !email.isNullOrBlank() && email.first().isLetterOrDigit() -> email.take(1).uppercase()
            else -> "?"
        }
    }

    /** One line under the name on the Settings row: "24 yrs · male · 65 kg" (pieces that are known). */
    fun summary(age: Int, sex: Sex, bodyweightKg: Double?, units: com.deb.pulse.log.UnitSystem = com.deb.pulse.log.UnitSystem.METRIC): String = listOfNotNull(
        "$age yrs", sex.word,
        bodyweightKg?.let {
            val v = com.deb.pulse.train.TrainMath.displayMass(it, units)
            val u = com.deb.pulse.train.TrainMath.weightUnit(units)
            com.deb.pulse.train.TrainMath.kg(com.deb.pulse.train.TrainMath.round1(v)) + " $u"
        },
    ).joinToString(" · ")
}

/** The avatar a main tab shows in its top bar (provided by the app shell; null in renders / tests = nothing). */
val LocalProfileAvatar = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

/** Draws [LocalProfileAvatar] when the shell provides one. */
@Composable
fun TabAvatar(modifier: Modifier = Modifier) { LocalProfileAvatar.current?.let { Box(modifier) { it() } } }

/** Circular avatar: the Google photo, or initials on a glass disc in the brand tint. ≥ 40 dp; 48 dp touch target. */
@Composable
fun ProfileAvatar(name: String?, email: String?, photo: ImageBitmap?, size: Dp = 40.dp, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val target = if (onClick != null) Modifier.size(maxOf(size, 48.dp)).clip(CircleShape).clickable(onClick = onClick)
        .semantics { role = Role.Button; contentDescription = "Profile" } else Modifier
    Box(modifier.then(target).testTag("profile-avatar"), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size).clip(CircleShape).drawBehind {
            val r = this.size.minDimension / 2
            // opaque mid → deep disc so the initials' ink can be checked against both ends (AA on the whole disc)
            drawCircle(Brush.radialGradient(0f to tk.brand.mid, 1f to tk.brand.deep, center = Offset(r * 0.7f, r * 0.5f), radius = r * 1.5f))
        }.border(1.dp, Brush.verticalGradient(listOf(tk.glass.line(0.55f), tk.glass.line(0.12f))), CircleShape), contentAlignment = Alignment.Center) {
            if (photo != null) Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else {
                val ink = com.deb.pulse.ui.theme.inkOnAll(listOf(tk.brand.mid, tk.brand.deep), tk.text.ink)
                Text(ProfileInitials.of(name, email), style = ty.labelL.copy(color = ink, fontSize = (size.value * 0.38f).sp), maxLines = 1, softWrap = false)
            }
        }
    }
}

/** The Google account photo (Firebase Auth), downloaded once to the cache dir; null when local or offline. */
object AvatarPhoto {
    suspend fun load(ctx: Context, url: String?): ImageBitmap? = if (url.isNullOrBlank()) null else withContext(Dispatchers.IO) {
        runCatching {
            val big = url.replace(Regex("=s\\d+-c$"), "=s192-c")
            val f = File(ctx.cacheDir, "avatar-${big.hashCode().toUInt()}.img")
            if (!f.exists() || f.length() == 0L) {
                val c = URL(big).openConnection() as HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 5000
                try { c.inputStream.use { i -> val bytes = i.readBytes(); if (bytes.size in 1..2_000_000) f.writeBytes(bytes) } } finally { c.disconnect() }
            }
            BitmapFactory.decodeFile(f.path)?.asImageBitmap()
        }.getOrNull()
    }
}

@Composable
fun rememberAccountPhoto(account: Account): ImageBitmap? {
    val ctx = LocalContext.current
    val photo by produceState<ImageBitmap?>(null, account.mode, account.email) {
        value = if (account.mode == AccountMode.GOOGLE) AvatarPhoto.load(ctx, com.deb.pulse.train.data.Cloud.currentPhotoUrl(ctx)) else null
    }
    return photo
}

/** Settings → Account → Profile row: avatar, name and a one-line summary, chevron. */
@Composable
fun ProfileRow(account: Account, age: Int, sex: Sex, units: com.deb.pulse.log.UnitSystem = com.deb.pulse.log.UnitSystem.METRIC, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val photo = rememberAccountPhoto(account)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(com.deb.pulse.ui.theme.PulseShapes.m).clickable(onClick = onClick)
            .padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3).semantics { role = Role.Button }.testTag("settings-profile"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfileAvatar(account.name, account.email, photo, 44.dp)
        Spacer(Modifier.width(PulseSpace.x3))
        Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
            Text("Profile", style = ty.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(listOf(account.name.ifBlank { "Add your name" }, ProfileInitials.summary(age, sex, account.bodyweightKg, units)).joinToString(" · "),
                style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        com.deb.pulse.ui.screens.Chevron(tk.text.tertiary)
    }
}

/**
 * The Profile screen: graphite hero with the large avatar and name, then [com.deb.pulse.ui.train.ProfileSection]
 * (About you form + Injuries). [body] is replaceable for renders / tests.
 */
@Composable
fun ProfileScreen(
    account: Account, photo: ImageBitmap?, onBack: () -> Unit, scroll: ScrollState = rememberScrollState(),
    body: @Composable () -> Unit,
) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            com.deb.pulse.ui.screens.SettingsHero("Profile", account.name.ifBlank { "Your profile" },
                "Used for heart-rate zones, calories, BMI and safer swaps.", back = "Back" to onBack,
                trailing = { ProfileAvatar(account.name, account.email, photo, 64.dp) })
            Column(Modifier.padding(horizontal = PulseSpace.edge).navigationBarsPadding()) {
                Spacer(Modifier.height(PulseSpace.x4))
                body()
                Spacer(Modifier.height(PulseSpace.x8))
            }
        }
        com.deb.pulse.ui.theme.StatusScrim(Modifier.align(Alignment.TopCenter), androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { scroll.value.toFloat() } })
    }
}
