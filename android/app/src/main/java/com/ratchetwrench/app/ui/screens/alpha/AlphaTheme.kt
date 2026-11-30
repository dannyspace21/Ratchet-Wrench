// AlphaTheme.kt — the Alpha tab's own look (issue #16): layered navy, thin borders, no shadows, IBM Plex Sans / Geologica / IBM Plex Mono
// (bundled in res/font under the SIL Open Font License; licences in assets/font-licenses.txt).  Same tokens as the web app's alpha.css.
// It follows the app's own light/dark choice, and changes nothing outside the Alpha tab.
package com.ratchetwrench.app.ui.screens.alpha

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.ratchetwrench.app.R

class AlphaColors(
    val l0: Color, val l1: Color, val l2: Color, val hi: Color, val line: Color, val line2: Color,
    val ink: Color, val ink2: Color, val ink3: Color, val acc: Color, val acc2: Color, val accInk: Color,
    val maint: Color, val repair: Color, val inspect: Color, val expense: Color, val fade0: Float, val fade1: Float,
    val warn: Color = Color(0xFFB45309),   // "ran long" / typo warnings (same as the web app)
) {
    fun kind(k: String): Color = when (k) { "repair" -> repair; "inspection" -> inspect; "expense" -> expense; else -> maint }
}

val AlphaDark = AlphaColors(Color(0xFF070E1A), Color(0xFF0C1524), Color(0xFF0F1D34), Color(0xFF253348), Color(0xFF252A35), Color(0xFF424751),
    Color(0xFFF2F2F3), Color(0xFFAFB0B6), Color(0xFF848592), Color(0xFF00E5A0), Color(0xFF00BCD4), Color(0xFF04231A),
    Color(0xFF2DD4BF), Color(0xFFFB7185), Color(0xFFA78BFA), Color(0xFFFBBF24), 0.45f, 0.04f, Color(0xFFF0B04A))
val AlphaLight = AlphaColors(Color(0xFFEEF2F7), Color(0xFFFFFFFF), Color(0xFFF5F7FB), Color(0xFFE3E9F2), Color(0xFFD9DFE8), Color(0xFFB9C2CF),
    Color(0xFF0F1D34), Color(0xFF44506A), Color(0xFF6B7489), Color(0xFF00916A), Color(0xFF0089A8), Color(0xFFFFFFFF),
    Color(0xFF0D9488), Color(0xFFE11D48), Color(0xFF7C3AED), Color(0xFFB45309), 0.30f, 0.03f)

@Composable
fun alphaColors(): AlphaColors = if (MaterialTheme.colorScheme.background.luminance() < 0.4f) AlphaDark else AlphaLight

object AlphaFonts {
    val text = FontFamily(Font(R.font.plex_sans_regular, FontWeight.Normal), Font(R.font.plex_sans_semibold, FontWeight.SemiBold))
    val head = FontFamily(Font(R.font.geologica_medium, FontWeight.Medium), Font(R.font.geologica_semibold, FontWeight.SemiBold))
    val mono = FontFamily(Font(R.font.plex_mono_regular, FontWeight.Normal))
}
