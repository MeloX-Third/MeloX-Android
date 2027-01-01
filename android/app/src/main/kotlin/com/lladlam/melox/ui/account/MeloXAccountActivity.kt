package com.lladlam.melox.ui.account

import androidx.compose.runtime.saveable.rememberSaveable
import com.lladlam.melox.ui.animation.MeloXPlaylistSlidePage
import com.lladlam.melox.ui.state.rememberRetainedPageState

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.lladlam.melox.core.network.thumbnailArtwork
import com.lladlam.melox.R
import com.lladlam.melox.core.account.NeteaseSessionStore
import com.lladlam.melox.core.account.rememberNeteaseSessionStore
import com.lladlam.melox.core.library.NeteaseLibraryClient
import com.lladlam.melox.core.library.NeteasePlaylistSummary
import com.lladlam.melox.core.network.MeloXAccountDetail
import com.lladlam.melox.core.network.MeloXNeteaseMembership
import com.lladlam.melox.core.network.MeloXNeteaseMembershipType
import com.lladlam.melox.core.network.MeloXSearchKind
import com.lladlam.melox.core.network.MeloXUserPlayRecord
import com.lladlam.melox.core.network.MeloXUserPlayRecordPeriod
import com.lladlam.melox.core.network.NeteaseAccountDetailsClient
import com.lladlam.melox.core.network.NeteaseSocialExtrasClient
import com.lladlam.melox.playback.PlaybackCommands
import com.lladlam.melox.ui.MeloXBottomContentClearance
import com.lladlam.melox.ui.collection.MeloXCollectionDetailActivity
import com.lladlam.melox.ui.search.MeloXSearchLaunchBus
import com.lladlam.melox.ui.finishMeloXPage
import com.lladlam.melox.ui.prepareMeloXPageWindow
import com.lladlam.melox.ui.startMeloXPage
import com.lladlam.melox.ui.glass.MeloXGlassButton
import com.lladlam.melox.ui.glass.MeloXGlassButtonStyle
import com.lladlam.melox.ui.glass.MeloXGlassCard
import com.lladlam.melox.ui.glass.MeloXGlassSegmentedControl
import com.lladlam.melox.ui.glass.MeloXPinnedListPage
import com.lladlam.melox.ui.glass.MeloXShapes
import com.lladlam.melox.ui.library.MeloXUnifiedPlaylistDetailScreen
import com.lladlam.melox.ui.theme.MeloXTheme
import com.lladlam.melox.ui.theme.meloXAppAppearanceIsDark
import com.lladlam.melox.ui.MeloXPageHost
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MeloXAccountActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val userId = intent.getLongExtra(EXTRA_USER_ID, -1L)
        if (userId <= 0L) {
            finish()
            return
        }
        enableEdgeToEdge()
        prepareMeloXPageWindow()
        setContent {
            MeloXPageHost {
                MeloXTheme {
                    AccountHomeScreen(userId, ::finishMeloXPage, isOwnProfile = intent.getBooleanExtra(EXTRA_OWN_PROFILE, false))
                }
            }
        }
    }

    companion object {
        internal const val EXTRA_USER_ID = "user_id"
        internal const val EXTRA_OWN_PROFILE = "own_profile"

        fun launch(context: Context, userId: Long, isOwnProfile: Boolean = false) {
            if (userId <= 0L) return
            context.startMeloXPage(
                Intent(context, MeloXAccountActivity::class.java)
                    .putExtra(EXTRA_USER_ID, userId)
                    .putExtra(EXTRA_OWN_PROFILE, isOwnProfile)
                    .apply { if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            )
        }
    }
}

@Composable
internal fun AccountHomeScreen(userId: Long, onBack: () -> Unit, isOwnProfile: Boolean = false) {
    val context = LocalContext.current
    val app = context.applicationContext
    val cookie = remember(app) { { NeteaseSessionStore.readCookie(app) } }
    val details = remember(app) { NeteaseAccountDetailsClient(cookie) }
    val social = remember(app) { NeteaseSocialExtrasClient(cookie, context = app) }
    val library = remember(app) { NeteaseLibraryClient(cookie, context = app) }
    val scope = rememberCoroutineScope()
    var profile by rememberRetainedPageState(userId) { mutableStateOf<MeloXAccountDetail?>(null) }
    var playlists by rememberRetainedPageState(userId) { mutableStateOf<List<NeteasePlaylistSummary>>(emptyList()) }
    var period by rememberSaveable(userId) { mutableStateOf(MeloXUserPlayRecordPeriod.Week) }
    var records by rememberRetainedPageState(userId) { mutableStateOf<List<MeloXUserPlayRecord>>(emptyList()) }
    var loading by remember(userId) { mutableStateOf(profile == null) }
    var error by remember(userId) { mutableStateOf<String?>(null) }
    var selectedPlaylist by rememberRetainedPageState(userId) { mutableStateOf<NeteasePlaylistSummary?>(null) }

    // Guards against a slow response of an older period overwriting the
    // records of the period the user actually selected.
    var rankGeneration by remember(userId) { mutableStateOf(0) }

    suspend fun loadRank(requested: MeloXUserPlayRecordPeriod) {
        val generation = rankGeneration + 1
        rankGeneration = generation
        period = requested
        records = emptyList()
        loading = true
        error = null
        runCatching { social.userPlayRecords(userId, requested) }
            .onSuccess { if (generation == rankGeneration) records = it }
            .onFailure { if (generation == rankGeneration) error = it.message ?: context.getString(R.string.player_rank_failed) }
        if (generation == rankGeneration) loading = false
    }

    suspend fun refresh() {
        loading = true
        error = null
        runCatching {
            details.userDetail(userId) to withContext(Dispatchers.IO) { library.userPlaylistsBlocking(userId) }
        }.onSuccess { (loadedProfile, loadedPlaylists) ->
            profile = loadedProfile
            playlists = loadedPlaylists
            val generation = rankGeneration + 1
            rankGeneration = generation
            runCatching { social.userPlayRecords(userId, period) }
                .onSuccess { if (generation == rankGeneration) records = it }
                .onFailure { if (generation == rankGeneration) error = it.message ?: context.getString(R.string.player_rank_failed) }
        }.onFailure { error = it.message ?: context.getString(R.string.account_profile_failed) }
        loading = false
    }

    LaunchedEffect(userId) { if (profile == null) refresh() }

    val dark = meloXAppAppearanceIsDark()
    val membership = if (isOwnProfile) rememberOwnMembership(userId) else null
    Box {
        MeloXPinnedListPage(
            title = stringResource(R.string.account_profile_title),
            onNavigateBack = onBack,
            bottomPadding = MeloXBottomContentClearance,
            backgroundDecoration = if (isOwnProfile) Modifier.accountProfileWaves(dark) else Modifier,
        ) {
            profile?.let { value ->
                item(key = "account-hero") {
                    AccountHero(value, playlists.size)
                }
                membership?.let { active ->
                    item(key = "account-membership") {
                        AccountMembershipCard(active, dark)
                    }
                }
            }

            if (loading && profile == null) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(64.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            }

            error?.let { message ->
                item(key = "error") {
                    MeloXGlassCard(Modifier.fillMaxWidth()) {
                        Text(message, color = MaterialTheme.colorScheme.error)
                        MeloXGlassButton(
                            onClick = { scope.launch { refresh() } },
                            modifier = Modifier.fillMaxWidth(),
                            style = MeloXGlassButtonStyle.BorderedProminent,
                            shape = MeloXShapes.capsule,
                        ) { Text(stringResource(R.string.account_retry)) }
                    }
                }
            }

            if (profile != null) {
                item(key = "rank-title") {
                    Text(stringResource(R.string.account_listening_rank), fontSize = 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
                }
                item(key = "rank-period") {
                    MeloXGlassSegmentedControl(
                        items = listOf(stringResource(R.string.player_rank_week), stringResource(R.string.player_rank_all_time)),
                        selectedIndex = if (period == MeloXUserPlayRecordPeriod.Week) 0 else 1,
                        onSelected = { index ->
                            val requested = if (index == 0) MeloXUserPlayRecordPeriod.Week else MeloXUserPlayRecordPeriod.AllTime
                            if (requested != period) scope.launch { loadRank(requested) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (loading && records.isEmpty()) {
                    item(key = "rank-loading") {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (records.isEmpty() && error == null) {
                    item(key = "rank-empty") {
                        Text(stringResource(R.string.player_rank_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val overview = buildAccountListeningOverview(records)
                if (!overview.isEmpty) {
                    item(key = "overview-title") {
                        Column(
                            Modifier.fillMaxWidth().padding(top = 12.dp, start = 4.dp, end = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(stringResource(R.string.profile_overview_title), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            val songs = stringResource(R.string.player_track_count, overview.totalTracks)
                            // Missing play counts are decoded as zero. Avoid reporting a partial total.
                            val summary = if (records.all { it.playCount > 0 }) {
                                songs + " · " + stringResource(R.string.player_play_count, overview.totalPlays)
                            } else songs
                            Text(
                                summary,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    item(key = "overview-bento") {
                        AccountListeningOverviewGrid(
                            overview = overview,
                            onPlayTracks = { startId ->
                                PlaybackCommands.playQueue(context, records.map(MeloXUserPlayRecord::song), startId)
                            },
                            onOpenArtist = { artist ->
                                val id = artist.artistId
                                if (id != null && id > 0L) {
                                    MeloXCollectionDetailActivity.launchArtist(context, id)
                                } else {
                                    MeloXSearchLaunchBus.post(artist.name, MeloXSearchKind.Artists)
                                    onBack()
                                }
                            },
                            onOpenAlbum = { album ->
                                val id = album.albumId
                                if (id != null && id > 0L) {
                                    MeloXCollectionDetailActivity.launchAlbum(context, id)
                                } else {
                                    MeloXSearchLaunchBus.post(album.name, MeloXSearchKind.Albums)
                                    onBack()
                                }
                            },
                        )
                    }
                }
                records.take(100).forEachIndexed { index, record ->
                    item(key = "rank-${period.name}-${record.song.id}") {
                        AccountRankRow(index, record) {
                            PlaybackCommands.playQueue(context, records.map(MeloXUserPlayRecord::song), record.song.id)
                        }
                    }
                }
            }

            if (playlists.isNotEmpty()) {
                item(key = "playlist-title") {
                    Text(stringResource(R.string.account_playlists_count, playlists.size), fontSize = 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 14.dp, start = 4.dp))
                }
                playlists.forEach { playlist ->
                    item(key = "playlist-${playlist.id}") {
                        AccountPlaylistRow(playlist) { selectedPlaylist = playlist }
                    }
                }
            }
        }
        MeloXPlaylistSlidePage(
            target = selectedPlaylist,
            onBack = { selectedPlaylist = null },
            pageId = selectedPlaylist?.id,
        ) { playlist ->
            MeloXUnifiedPlaylistDetailScreen(playlist = playlist, onBack = { selectedPlaylist = null })
        }
    }
}

@Composable
private fun rememberOwnMembership(userId: Long): MeloXNeteaseMembership? {
    val session = rememberNeteaseSessionStore()
    var refresh by remember(userId) { mutableIntStateOf(0) }
    LifecycleResumeEffect(userId) {
        session.reloadFromStorage()
        refresh++
        onPauseOrDispose {}
    }
    val cookie = session.cookie
    var membership by remember(userId, cookie) { mutableStateOf<MeloXNeteaseMembership?>(null) }
    LaunchedEffect(userId, cookie, refresh) {
        if (refresh == 0 || !NeteaseSessionStore.containsMusicU(cookie)) return@LaunchedEffect
        membership = try {
            NeteaseAccountDetailsClient(cookieProvider = { cookie }).ownMembership(userId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    return membership
}

@Composable
private fun AccountMembershipCard(membership: MeloXNeteaseMembership, dark: Boolean) {
    val shape = MeloXShapes.compact
    val titleStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    val tierColor = when (membership.type) {
        MeloXNeteaseMembershipType.SVIP -> if (dark) Color(0xFFE1BC72) else Color(0xFF805813)
        MeloXNeteaseMembershipType.VIP -> if (dark) Color(0xFFE49C86) else Color(0xFF9A4838)
    }
    val tier = membership.level?.let {
        stringResource(R.string.account_membership_type_and_level, membership.type.name, it)
    } ?: membership.type.name
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 53.dp)
            .background(if (dark) Color.Black else Color.White, shape)
            .border(1.dp, if (dark) Color(0xFF2F3035) else Color(0xFFE3E3E8), shape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.account_membership_title),
            modifier = Modifier.weight(1f),
            style = titleStyle,
        )
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text(tier, color = tierColor, style = titleStyle, textAlign = TextAlign.End)
            Text(
                text = pluralStringResource(R.plurals.account_membership_remaining_days, membership.remainingDays, membership.remainingDays),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.End,
            )
        }
    }
}

private fun Modifier.accountProfileWaves(dark: Boolean): Modifier = drawWithCache {
    val w = size.width
    val h = size.height
    fun ribbon(left: Float, right: Float, thickness: Float) = Path().apply {
        moveTo(-w * .12f, left * h)
        cubicTo(w * .38f, (left + .12f) * h, w * .57f, (right - .11f) * h, w * 1.12f, right * h)
        lineTo(w * 1.12f, (right + thickness) * h)
        cubicTo(w * .58f, (right + thickness - .10f) * h, w * .37f, (left + thickness + .10f) * h, -w * .12f, (left + thickness) * h)
        close()
    }
    val upper = ribbon(.22f, .01f, .25f)
    val lower = ribbon(.75f, .42f, .19f)
    val base = if (dark) Color(0xFF151518) else Color(0xFFEDEEF1)
    val highlight = if (dark) Color(0xFF252529) else Color.White
    val topLight = Brush.linearGradient(
        listOf(Color.Transparent, highlight.copy(alpha = .64f), Color.Transparent),
        start = Offset(0f, h * .39f),
        end = Offset(w, 0f),
    )
    val bottomLight = Brush.linearGradient(
        listOf(Color.Transparent, highlight.copy(alpha = .48f), Color.Transparent),
        start = Offset(0f, h * .84f),
        end = Offset(w, h * .45f),
    )
    onDrawBehind {
        drawRect(base)
        drawPath(upper, topLight)
        drawPath(lower, bottomLight)
    }
}

@Composable
private fun AccountListeningOverviewGrid(
    overview: AccountListeningOverview,
    onPlayTracks: (Long) -> Unit,
    onOpenArtist: (AccountTopArtist) -> Unit,
    onOpenAlbum: (AccountTopAlbum) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (overview.topArtists.isNotEmpty() || overview.topAlbums.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                overview.topArtists.firstOrNull()?.let { leadArtist ->
                    AccountCollageSummaryCard(
                        title = stringResource(R.string.profile_top_artists),
                        headline = leadArtist.name,
                        subtitle = overview.topArtists.take(3).joinToString(" · ") { it.name },
                        artworks = overview.topArtists.mapNotNull { it.artworkUrl }.distinct().take(4),
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenArtist(leadArtist) },
                    )
                }
                overview.topAlbums.firstOrNull()?.let { leadAlbum ->
                    AccountCollageSummaryCard(
                        title = stringResource(R.string.profile_top_albums),
                        headline = leadAlbum.name,
                        subtitle = overview.topAlbums.take(3).joinToString(" · ") { it.name },
                        artworks = overview.topAlbums.mapNotNull { it.artworkUrl }.distinct().take(4),
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenAlbum(leadAlbum) },
                    )
                }
            }
        }

        if (overview.topTracks.isNotEmpty()) {
            MeloXGlassCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.profile_top_tracks), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(
                            stringResource(R.string.profile_tap_to_play),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        overview.topTracks.take(4).forEach { record ->
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onPlayTracks(record.song.id) },
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                AsyncImage(
                                    model = thumbnailArtwork(record.song.artworkUrl),
                                    contentDescription = record.song.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                )
                                Text(
                                    record.song.name,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    record.song.artists,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        repeat((4 - overview.topTracks.size.coerceAtMost(4)).coerceAtLeast(0)) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountCollageSummaryCard(
    title: String,
    headline: String,
    subtitle: String,
    artworks: List<String>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    MeloXGlassCard(modifier = modifier, onClick = onClick) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
            val slots = List(4) { index -> artworks.getOrNull(index) ?: artworks.firstOrNull() }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    AccountCollageCell(slots[0], Modifier.weight(1f).fillMaxSize())
                    AccountCollageCell(slots[1], Modifier.weight(1f).fillMaxSize())
                }
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    AccountCollageCell(slots[2], Modifier.weight(1f).fillMaxSize())
                    AccountCollageCell(slots[3], Modifier.weight(1f).fillMaxSize())
                }
            }
            Text(
                headline,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AccountCollageCell(url: String?, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun AccountHero(profile: MeloXAccountDetail, playlistCount: Int) {
    MeloXGlassCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            AsyncImage(
                model = profile.avatarUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(132.dp).clip(CircleShape),
            )
            Text(profile.nickname, fontSize = 25.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            profile.signature?.takeIf(String::isNotBlank)?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Text(stringResource(R.string.account_level_listens, profile.level, profile.listenSongs), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.account_user_id, profile.userId), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .72f))
            Row(Modifier.fillMaxWidth().padding(top = 5.dp)) {
                AccountMetric(profile.follows, stringResource(R.string.account_following), Modifier.weight(1f))
                AccountMetric(profile.followers, stringResource(R.string.account_followers), Modifier.weight(1f))
                AccountMetric(playlistCount, stringResource(R.string.account_playlists), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun AccountMetric(value: Int, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value.toString(), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AccountRankRow(index: Int, record: MeloXUserPlayRecord, onClick: () -> Unit) {
    MeloXGlassCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${index + 1}", modifier = Modifier.size(30.dp), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            AsyncImage(thumbnailArtwork(record.song.artworkUrl), null, contentScale = ContentScale.Crop, modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)))
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(record.song.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(record.song.artists, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (record.playCount > 0) {
                Text(stringResource(R.string.player_play_count, record.playCount), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun AccountPlaylistRow(playlist: NeteasePlaylistSummary, onClick: () -> Unit) {
    MeloXGlassCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(thumbnailArtwork(playlist.coverUrl), null, contentScale = ContentScale.Crop, modifier = Modifier.size(54.dp).clip(RoundedCornerShape(11.dp)))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(playlist.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.player_track_count, playlist.trackCount), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("›", fontSize = 24.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
