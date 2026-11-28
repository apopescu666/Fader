import SwiftUI
import FaderCore

struct NowPlayingView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var player: FaderPlayer
    @EnvironmentObject private var radio: RadioController
    @EnvironmentObject private var favorites: MusicFavorites
    @Environment(\.colorScheme) private var colorScheme

    @State private var showPlaylistPicker = false
    @State private var playlistTracks: [Track] = []
    @State private var showUpNext = false

    var body: some View {
        ZStack {
            background.ignoresSafeArea()
            ScrollView {
                VStack(spacing: 20) {
                    HStack {
                        Button {
                            Haptic.tap()
                            app.openPlayingSource()
                        } label: {
                            Image(systemName: "chevron.left")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(FaderTheme.textSecondary)
                                .frame(width: 30, height: 30)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Back to list")
                        Text("NOW PLAYING")
                            .font(.system(size: 10, weight: .bold))
                            .tracking(1.1)
                            .foregroundStyle(FaderTheme.textTertiary)
                        Spacer()
                        AirPlayRouteButton()
                            .frame(width: 34, height: 34)
                        Menu {
                            if app.presentation == .music, let track = player.currentTrack {
                                Button {
                                    playlistTracks = [track]
                                    showPlaylistPicker = true
                                } label: { Label("Add to Playlist", systemImage: "music.note.list") }
                                Button {
                                    app.addTrackToQueue(track)
                                } label: { Label("Add to Queue", systemImage: "text.badge.plus") }
                                Divider()
                            }
                            Button {
                                app.selectedTab = .library
                                app.libraryPath = [.queue]
                            } label: { Label("Current Queue", systemImage: "text.line.first.and.arrowtriangle.forward") }
                            if app.presentation == .radio, let station = radio.station {
                                Button {
                                    app.selectedTab = .radio
                                    app.radioPath = [.station(station)]
                                } label: { Label("Station Page", systemImage: "dot.radiowaves.left.and.right") }
                                Button { showUpNext = true } label: { Label("Up Next", systemImage: "list.bullet") }
                            }
                            if app.presentation == .music {
                                Button { app.selectedTab = .library } label: {
                                    Label("Library", systemImage: "square.stack")
                                }
                            }
                        } label: {
                            Image(systemName: "ellipsis.circle")
                                .font(.system(size: 18))
                                .foregroundStyle(FaderTheme.textSecondary)
                        }
                    }
                    .padding(.horizontal, 22)

                    SourceToggle(source: $app.presentation)
                        .padding(.top, -6)

                    if app.presentation == .music {
                        musicContent
                    } else {
                        radioContent
                    }
                }
                .padding(.top, 10)
                .padding(.bottom, 34)
            }
        }
        .sheet(isPresented: $showPlaylistPicker) {
            PlaylistPickerSheet(tracks: playlistTracks)
        }
        .sheet(isPresented: $showUpNext) {
            UpNextSheet()
        }
        .onChange(of: app.presentation) { _, _ in Haptic.select() }
    }

    private var background: some View {
        ZStack {
            if colorScheme == .dark {
                FaderTheme.nowPlayingGradient
            } else {
                LinearGradient(colors: [FaderTheme.accent.opacity(0.15),
                                        FaderTheme.background, FaderTheme.background],
                               startPoint: .top, endPoint: .bottom)
            }
            Circle()
                .fill(FaderTheme.accent.opacity(colorScheme == .dark ? 0.16 : 0.1))
                .frame(width: 360, height: 360)
                .blur(radius: 70)
                .offset(x: 150, y: -260)
        }
    }

    // MARK: - Music

    @ViewBuilder private var musicContent: some View {
        if let track = player.currentTrack {
            ArtworkView(track: track, size: 270, corner: 20)
                .shadow(color: .black.opacity(0.24), radius: 24, y: 14)
                .padding(.top, 4)

            VStack(spacing: 4) {
                Text(track.title)
                    .font(.system(size: 23, weight: .bold, design: .rounded))
                    .foregroundStyle(FaderTheme.textPrimary)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                Text(track.artist.isEmpty ? "Unknown artist" : track.artist)
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(FaderTheme.textSecondary)
                    .lineLimit(1)
                if !track.album.isEmpty {
                    Text(track.album)
                        .font(.system(size: 11))
                        .foregroundStyle(FaderTheme.textTertiary)
                        .lineLimit(1)
                }
                HStack(spacing: 6) {
                    Image(systemName: player.isFolderPlayback ? "folder" : "text.line.first.and.arrowtriangle.forward")
                        .font(.system(size: 8))
                    Text(player.source.kind == .remote
                         ? "NAS · \(player.source.name.isEmpty ? "WebDAV" : player.source.name)"
                         : (player.source.name.isEmpty ? "Music" : player.source.name))
                        .lineLimit(1)
                }
                .font(.system(size: 10, weight: .medium))
                .foregroundStyle(FaderTheme.textTertiary)
                .padding(.top, 2)
            }
            .padding(.horizontal, 28)

            VStack(spacing: 12) {
                SeekBar(elapsed: player.elapsed, duration: player.currentDuration) { value in
                    player.seek(to: value)
                }
                .padding(.horizontal, 26)

                TransportControls(
                    isPlaying: player.isPlaying,
                    canNext: player.canGoNext,
                    canPrevious: player.canGoPrevious,
                    shuffleOn: player.shuffle,
                    repeatMode: player.repeatMode,
                    onShuffle: { player.toggleShuffle() },
                    onPrevious: { player.previous() },
                    onPlay: { player.togglePlay() },
                    onNext: { player.next(manual: true) },
                    onRepeat: { player.cycleRepeat() },
                    large: true
                )
                .padding(.top, 2)
            }

            HStack(spacing: 8) {
                actionButton(icon: "text.line.first.and.arrowtriangle.forward", title: "Queue") {
                    app.selectedTab = .library
                    app.libraryPath = [.queue]
                }
                actionButton(icon: "music.note.list", title: "Playlist") {
                    playlistTracks = [track]
                    showPlaylistPicker = true
                }
                actionButton(icon: favorites.isFavorite(track.path) ? "heart.fill" : "heart",
                             title: "Favorite") {
                    Haptic.tap()
                    _ = app.toggleFavorite(track,
                                           folderName: player.source.name.isEmpty ? "Music" : player.source.name,
                                           folderURL: player.source.identifier)
                }
                actionButton(icon: "scope", title: "Source") {
                    app.openPlayingSource()
                }
            }
            .padding(.horizontal, 26)
            .padding(.top, 4)

            VStack(spacing: 12) {
                VolumeControl(value: Binding(get: { player.volume },
                                             set: { player.setVolume($0) }),
                              muted: player.isMuted,
                              onMute: { player.toggleMute() })
                if player.currentTrack?.isRemote == true {
                    Text("Crossfade applies to local files; NAS streams play directly.")
                        .font(.system(size: 10))
                        .foregroundStyle(FaderTheme.textTertiary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    HStack(spacing: 12) {
                        Image(systemName: "arrow.left.arrow.right")
                            .font(.system(size: 11))
                            .foregroundStyle(FaderTheme.textTertiary)
                        Slider(value: Binding(get: { player.crossfade },
                                              set: { player.setCrossfade($0) }),
                               in: 0...10, step: 0.5)
                            .tint(FaderTheme.accent)
                        Text(String(format: "%.1fs", player.crossfade))
                            .font(.system(size: 10, weight: .medium).monospacedDigit())
                            .foregroundStyle(FaderTheme.textTertiary)
                            .frame(width: 36, alignment: .trailing)
                    }
                }
            }
            .padding(.horizontal, 26)
            .padding(.top, 4)

        } else {
            EmptyStateView(symbol: "music.note", title: "Nothing playing",
                           message: "Choose a song from your library, queue or search.",
                           actionTitle: "Browse Library") {
                app.selectedTab = .library
                app.libraryPath = []
            }
            .padding(.top, 80)
        }
    }

    // MARK: - Radio

    @ViewBuilder private var radioContent: some View {
        if let station = radio.station {
            RadioLogoView(station: station, size: 240, corner: 28)
                .shadow(color: .black.opacity(0.26), radius: 26, y: 14)
                .padding(.top, 4)

            VStack(spacing: 5) {
                HStack(spacing: 7) {
                    Text(station.name)
                        .font(.system(size: 23, weight: .bold, design: .rounded))
                        .foregroundStyle(FaderTheme.textPrimary)
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                    if station.isHLSStream {
                        Text("HLS")
                            .font(.system(size: 8, weight: .bold))
                            .foregroundStyle(FaderTheme.textSecondary)
                            .padding(.horizontal, 4)
                            .padding(.vertical, 2)
                            .background(FaderTheme.controlFill, in: RoundedRectangle(cornerRadius: 3))
                    }
                }
                Text(radio.displayTitle)
                    .font(.system(size: 14, weight: .medium))
                    .foregroundStyle(FaderTheme.textSecondary)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                Text(radio.displayArtist)
                    .font(.system(size: 12))
                    .foregroundStyle(FaderTheme.textTertiary)
                    .lineLimit(1)
                HStack(spacing: 8) {
                    LiveBadge(playing: radio.state == .playing)
                    Text(radio.state.label)
                        .font(.system(size: 9, weight: .semibold))
                        .foregroundStyle(radio.state == .error ? FaderTheme.danger : FaderTheme.textTertiary)
                }
                .padding(.top, 2)
            }
            .padding(.horizontal, 28)

            if let message = radio.errorMessage {
                Text(message)
                    .font(.system(size: 11))
                    .foregroundStyle(FaderTheme.danger)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 32)
            }

            TransportControls(
                isPlaying: radio.state == .playing,
                canNext: radio.canGoNext,
                canPrevious: radio.canGoPrevious,
                onPrevious: { radio.previous() },
                onPlay: { radio.togglePlayPause() },
                onNext: { radio.next() },
                large: true
            )
            .padding(.top, 2)

            VolumeControl(value: Binding(get: { radio.volume },
                                         set: { radio.volume = $0 }))
                .padding(.horizontal, 26)

            HStack(spacing: 10) {
                Button {
                    let favorite = radio.toggleFavorite(station)
                    app.showToast(favorite ? "Added to Favorites." : "Removed from Favorites.",
                                  symbol: favorite ? "heart.fill" : "heart")
                } label: {
                    Label(radio.isFavorite(station) ? "Favorite" : "Favorite",
                          systemImage: radio.isFavorite(station) ? "heart.fill" : "heart")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(radio.isFavorite(station) ? FaderTheme.danger : FaderTheme.textSecondary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 11)
                        .background(FaderTheme.card, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                }
                .buttonStyle(.plain)
                actionButton(icon: "list.bullet", title: "Up Next") { showUpNext = true }
                actionButton(icon: "dot.radiowaves.left.and.right", title: "Station") {
                    app.selectedTab = .radio
                    app.radioPath = [.station(station)]
                }
            }
            .padding(.horizontal, 26)
            .padding(.top, 4)
        } else {
            EmptyStateView(symbol: "dot.radiowaves.left.and.right", title: "No station selected",
                           message: "Browse Favorites, Recently Played or discover a new station.",
                           actionTitle: "Browse Radio") {
                app.selectedTab = .radio
                app.radioPath = []
            }
            .padding(.top, 80)
        }
    }

    private func actionButton(icon: String, title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Label(title, systemImage: icon)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(FaderTheme.textSecondary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 11)
                .background(FaderTheme.card, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
        }
        .buttonStyle(.plain)
    }
}
