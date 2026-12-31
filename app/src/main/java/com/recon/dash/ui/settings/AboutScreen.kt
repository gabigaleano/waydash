package com.recon.dash.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.recon.dash.BuildConfig
import com.recon.dash.R
import com.recon.dash.ui.theme.DarkBackground
import com.recon.dash.ui.theme.GoldAccent
import com.recon.dash.ui.theme.OnSurface
import com.recon.dash.ui.theme.Space
import com.recon.dash.ui.theme.TextSize

private const val REPO = "https://github.com/gabigaleano/waydash"

/** Version, legal notice and credits. A summary of docs/LEGAL_NOTES.md that reads without internet. */
@Composable
internal fun AboutScreen(onLicensesTap: () -> Unit, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = Space.xl)
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(Space.l))
        BackTitle(stringResource(R.string.settings_section_about), onBack)
        Spacer(Modifier.height(Space.xs))
        Text(
            stringResource(R.string.settings_about_version, stringResource(R.string.app_name), BuildConfig.VERSION_NAME),
            color = OnSurface.copy(alpha = 0.65f), fontSize = TextSize.small,
        )

        Topic(R.string.about_independent_title, R.string.about_independent, R.string.about_pictures)
        Topic(R.string.about_riding_title, R.string.about_riding, R.string.about_cameras)
        Topic(R.string.about_license_title, R.string.about_license, R.string.about_origin)
        Link(R.string.about_licenses_link, onLicensesTap)
        WebLink(R.string.update_source_code, REPO)
        WebLink(R.string.about_recon_dash_link, "https://github.com/dubey44/recon-dash")
        Topic(R.string.about_data_title, R.string.about_data_map, R.string.about_data_fuel, R.string.about_data_unverified, R.string.about_data_weather, R.string.about_data_cameras, R.string.about_data_adapted)
        WebLink(R.string.about_osm_link, "https://www.openstreetmap.org/copyright")
        WebLink(R.string.about_overture_link, "https://docs.overturemaps.org/attribution/")
        WebLink(R.string.about_weather_link, "https://open-meteo.com/")
        Topic(R.string.about_privacy_title, R.string.about_privacy_phone, R.string.about_privacy_internet)
        WebLink(R.string.about_notice_link, "$REPO/blob/main/docs/LEGAL_NOTES.md")
        WebLink(R.string.about_report_link, "$REPO/issues")
        WebLink(R.string.about_contact_link, "mailto:waydash.contacto@gmail.com")
        Spacer(Modifier.height(Space.xxxl))
    }
}

@Composable
internal fun BackTitle(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.settings_back),
            color = GoldAccent,
            fontSize = TextSize.body,
            modifier = Modifier
                .clickable(onClick = onBack)
                .padding(end = Space.l, top = Space.s, bottom = Space.s),
        )
        Text(title, color = OnSurface, fontSize = TextSize.title, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Topic(title: Int, vararg paragraphs: Int) {
    Spacer(Modifier.height(Space.xxl))
    Text(stringResource(title), color = OnSurface, fontSize = TextSize.button, fontWeight = FontWeight.SemiBold)
    for (p in paragraphs) {
        Spacer(Modifier.height(Space.xs))
        Text(stringResource(p), color = OnSurface.copy(alpha = 0.65f), fontSize = TextSize.small, lineHeight = 19.sp)
    }
    Spacer(Modifier.height(Space.xxs))
}

@Composable
private fun Link(label: Int, onClick: () -> Unit) {
    Text(
        stringResource(label),
        color = GoldAccent,
        fontSize = TextSize.body,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = Space.sm),
    )
}

@Composable
private fun WebLink(label: Int, url: String) {
    val browser = LocalUriHandler.current
    Link(label) { runCatching { browser.openUri(url) } }
}
