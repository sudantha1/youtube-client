package io.github.aedev.flow.ui.screens.settings.index

import io.github.aedev.flow.ui.components.settings.SettingEntry
import io.github.aedev.flow.ui.screens.equalizer.EqualizerIndex

/** Every option in Settings, in the order the pages show them. */
internal object SettingsIndex {
    private val hiddenOnDeviceDestinations =
        setOf(
            io.github.aedev.flow.ui.components.settings.SettingsDestination.TASTE,
            io.github.aedev.flow.ui.components.settings.SettingsDestination.TOPICS,
            io.github.aedev.flow.ui.components.settings.SettingsDestination.PROFILES,
            io.github.aedev.flow.ui.components.settings.SettingsDestination.BACKUP,
            io.github.aedev.flow.ui.components.settings.SettingsDestination.SYNC,
            io.github.aedev.flow.ui.components.settings.SettingsDestination.LOCAL_MEDIA,
        )

    val all: List<SettingEntry> by lazy {
        (DestinationIndex.all.filterNot { it.destination in hiddenOnDeviceDestinations }) +
            AppearanceIndex.all +
            ThemeIndex.all +
            CustomThemeIndex.all +
            FontIndex.all +
            NavigationBarIndex.all +
            DateTimeIndex.all +
            PlayerAppearanceIndex.all +
            LanguageRegionIndex.all +
            PlaybackIndex.all +
            EqualizerIndex.all +
            BufferIndex.all +
            QualityIndex.all +
            ContentIndex.all +
            MusicHomeIndex.all +
            LibrarySectionsIndex.all +
            IntegrationsIndex.all +
            ScrobblingIndex.all +
            DiscordPresenceIndex.all +
            DownloadsIndex.all +
            ChannelAutoDownloadIndex.all +
            NotificationsIndex.all +
            NetworkIndex.all +
            HistoryIndex.all +
            WellbeingIndex.all +
            SecurityIndex.all +
            WidgetsIndex.all +
            DiagnosticsIndex.all +
            AboutIndex.all
    }
}
