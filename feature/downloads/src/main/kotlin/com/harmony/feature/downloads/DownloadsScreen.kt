package com.harmony.feature.downloads

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.material3.MaterialTheme
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.harmony.core.ui.component.GlassCard
import com.harmony.core.ui.component.EditorialPalette
import com.harmony.core.ui.component.EditorialPill
import com.harmony.core.ui.component.EditorialSectionLabel
import com.harmony.core.ui.component.animatedEditorialPalette
import com.harmony.core.ui.component.LocalFloatingChromeHeight
import com.harmony.domain.analysis.model.SpectralReport

/**
 * Sources: the provider check (Tidal, Qobuz, Amazon…) and a SpotiFLAC search,
 * opened from a download that needs a check. Getting music itself is on Add.
 */
@Composable
fun DownloadsScreen(
    onOpenRecognize: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    viewModel: DownloadsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(Unit) { viewModel.prepareSpotiFlacVerification() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.downloadsHostResumed()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val actions = GetMusicActions(
        onQueryChange = viewModel::setQuery,
        onSearch = viewModel::searchSelectedSource,
        onSelect = viewModel::selectSpotiFlacSearchResult,
        onGet = viewModel::downloadSpotiFlacSearchResult,
        onGetIdentified = viewModel::requestDownloadForIdentifiedTrack,
        onCancelSpotiFlac = viewModel::cancelSpotiFlacDownload,
        onOpenVerification = { url ->
            if (openProviderVerificationBrowser(context, url)) viewModel.providerVerificationOpened()
            else viewModel.providerVerificationLaunchFailed()
        },
        onCheckAndRetry = viewModel::checkProviderVerificationAndRetry,
        onRetry = viewModel::retryFailedEngineDownload,
        onToggleDetails = viewModel::toggleErrorDetails,
        onRecognize = onOpenRecognize,
        onGetAnyway = viewModel::getAnyway,
        onVerifyAllProviders = viewModel::verifyAllProvidersManually,
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(com.harmony.core.ui.theme.Room.ground)
            .verticalScroll(rememberScrollState())
            .padding(bottom = LocalFloatingChromeHeight.current + 16.dp),
    ) {
        com.harmony.core.ui.room.RoomTopBar(
            androidx.compose.ui.res.stringResource(R.string.get_title),
            onBack = onBack,
        )
        SourcesBody(state, actions)
    }
}

internal fun openProviderVerificationBrowser(context: Context, authUrl: String): Boolean {
    val uri = runCatching { Uri.parse(authUrl) }.getOrNull() ?: return false
    if (!uri.scheme.orEmpty().equals("https", ignoreCase = true)) return false
    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
    }
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
