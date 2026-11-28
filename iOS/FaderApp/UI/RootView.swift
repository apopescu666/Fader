import SwiftUI
import FaderCore

struct RootView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var player: FaderPlayer
    @EnvironmentObject private var radio: RadioController
    @EnvironmentObject private var library: LibraryManager

    var body: some View {
        ZStack {
            TabView(selection: $app.selectedTab) {
                LibraryRootView()
                    .safeAreaInset(edge: .bottom, spacing: 0) { miniPlayer(for: .library) }
                    .tabItem { Label("Library", systemImage: "square.stack") }
                    .tag(FaderTab.library)
                RadioRootView()
                    .safeAreaInset(edge: .bottom, spacing: 0) { miniPlayer(for: .radio) }
                    .tabItem { Label("Radio", systemImage: "dot.radiowaves.left.and.right") }
                    .tag(FaderTab.radio)
                SearchRootView()
                    .safeAreaInset(edge: .bottom, spacing: 0) { miniPlayer(for: .search) }
                    .tabItem { Label("Search", systemImage: "magnifyingglass") }
                    .tag(FaderTab.search)
                NowPlayingView()
                    .tabItem { Label("Playing", systemImage: "play.circle") }
                    .tag(FaderTab.playing)
            }
            .tint(FaderTheme.accent)

            if !app.isReady {
                LaunchView()
                    .transition(.opacity)
            }

            VStack {
                if let toast = app.toast {
                    FaderToastView(toast: toast)
                        .padding(.horizontal, 18)
                        .padding(.top, 8)
                }
                Spacer()
            }
            .animation(.spring(response: 0.35, dampingFraction: 0.85), value: app.toast)
            .allowsHitTesting(false)
        }
        .background(FaderTheme.background.ignoresSafeArea())
        .preferredColorScheme(app.preferredColorScheme)
        .task {
            await app.start()
        }
        .onOpenURL { url in
            Task { await app.handleOpenURL(url) }
        }
        .onChange(of: app.selectedTab) { _, _ in
            Haptic.select()
        }
    }

    private var hasNowPlaying: Bool {
        player.currentTrack != nil || radio.station != nil
    }

    @ViewBuilder
    private func miniPlayer(for tab: FaderTab) -> some View {
        if app.selectedTab == tab && tab != .playing && hasNowPlaying {
            MiniPlayerView()
                .padding(.horizontal, 10)
                .padding(.bottom, 6)
                .transition(.move(edge: .bottom).combined(with: .opacity))
        }
    }
}

struct LaunchView: View {
    @State private var pulse = false

    var body: some View {
        ZStack {
            FaderTheme.background.ignoresSafeArea()
            VStack(spacing: 18) {
                FaderMark(size: 72)
                    .scaleEffect(pulse ? 1.04 : 0.96)
                    .animation(.easeInOut(duration: 1.2).repeatForever(autoreverses: true), value: pulse)
                VStack(spacing: 4) {
                    Text("Fader")
                        .font(.system(size: 30, weight: .bold, design: .rounded))
                        .foregroundStyle(FaderTheme.textPrimary)
                    Text("Stage 2 · iPhone")
                        .font(.system(size: 11, weight: .semibold))
                        .tracking(1.2)
                        .foregroundStyle(FaderTheme.textTertiary)
                }
                ProgressView()
                    .tint(FaderTheme.accent)
                    .padding(.top, 8)
            }
        }
        .onAppear { pulse = true }
    }
}

struct MiniPlayerView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var player: FaderPlayer
    @EnvironmentObject private var radio: RadioController

    private enum Active {
        case music, radio
    }

    private var active: Active {
        if radio.isActive && (radio.state == .playing || radio.state == .buffering
            || radio.state == .connecting || radio.state == .reconnecting
            || (radio.state == .paused && !player.isPlaying)) {
            return .radio
        }
        if player.currentTrack != nil { return .music }
        if radio.station != nil { return .radio }
        return .music
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 6) {
                Button {
                    Haptic.tap()
                    app.selectedTab = .playing
                } label: {
                    HStack(spacing: 10) {
                        switch active {
                        case .music:
                            ArtworkView(track: player.currentTrack, size: 38, corner: 8)
                        case .radio:
                            if let station = radio.station {
                                RadioLogoView(station: station, size: 38, corner: 8)
                            } else {
                                FaderMark(size: 38)
                            }
                        }
                        VStack(alignment: .leading, spacing: 2) {
                            Text(title)
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(FaderTheme.textPrimary)
                                .lineLimit(1)
                            Text(subtitle)
                                .font(.system(size: 11))
                                .foregroundStyle(FaderTheme.textSecondary)
                                .lineLimit(1)
                        }
                        Spacer(minLength: 0)
                    }
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Open Now Playing")
                if active == .radio {
                    LiveBadge(playing: radio.state == .playing)
                        .scaleEffect(0.85)
                }
                Button {
                    Haptic.tap()
                    if active == .radio { radio.previous() } else { player.previous() }
                } label: {
                    Image(systemName: "backward.fill")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(canPrevious ? FaderTheme.textPrimary : FaderTheme.textTertiary.opacity(0.4))
                        .frame(width: 26, height: 32)
                }
                .buttonStyle(.plain)
                .disabled(!canPrevious)
                .accessibilityLabel("Previous")
                Button {
                    Haptic.tap()
                    if active == .radio { radio.togglePlayPause() } else { player.togglePlay() }
                } label: {
                    Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(FaderTheme.textPrimary)
                        .frame(width: 32, height: 32)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(isPlaying ? "Pause" : "Play")
                Button {
                    Haptic.tap()
                    if active == .radio { radio.next() } else { player.next(manual: true) }
                } label: {
                    Image(systemName: "forward.fill")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(canNext ? FaderTheme.textPrimary : FaderTheme.textTertiary.opacity(0.4))
                        .frame(width: 26, height: 32)
                }
                .buttonStyle(.plain)
                .disabled(!canNext)
                .accessibilityLabel("Next")
                Button {
                    Haptic.tap()
                    if active == .radio {
                        app.openRadioSource()
                    } else {
                        app.openPlayingSource()
                    }
                } label: {
                    Image(systemName: "scope")
                        .font(.system(size: 14, weight: .medium))
                        .foregroundStyle(FaderTheme.textSecondary)
                        .frame(width: 28, height: 32)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(active == .radio
                                    ? "Go to the current radio station"
                                    : "Go to the list this song plays from")
            }
            .padding(.horizontal, 10)
            .padding(.top, 7)
            .padding(.bottom, 5)

            if active == .music, player.currentDuration > 0 {
                VStack(spacing: 3) {
                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Capsule().fill(FaderTheme.controlFill)
                            Capsule().fill(FaderTheme.accent)
                                .frame(width: geo.size.width * min(max(player.progress, 0), 1))
                        }
                    }
                    .frame(height: 2)
                    HStack {
                        Text(time(player.elapsed))
                        Spacer()
                        Text(time(player.currentDuration))
                    }
                    .font(.system(size: 9, weight: .medium).monospacedDigit())
                    .foregroundStyle(FaderTheme.textTertiary)
                }
                .padding(.horizontal, 12)
                .padding(.bottom, 5)
            }
        }
        .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 15, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .strokeBorder(FaderTheme.separator.opacity(0.6), lineWidth: 0.5)
        )
        .shadow(color: .black.opacity(0.12), radius: 10, y: 4)
        .contextMenu {
            Button { app.selectedTab = .playing } label: { Label("Open Player", systemImage: "play.circle") }
            Button {
                if active == .radio { radio.stop() } else { player.stop() }
            } label: { Label("Stop", systemImage: "stop.fill") }
        }
    }

    private var title: String {
        switch active {
        case .music: return player.currentTrack?.title ?? "Nothing Playing"
        case .radio: return radio.station?.name ?? "Radio"
        }
    }

    private var subtitle: String {
        switch active {
        case .music:
            if let track = player.currentTrack {
                return track.artist.isEmpty ? player.source.name : track.artist
            }
            return "Choose a song"
        case .radio:
            return radio.displayArtist.isEmpty ? (radio.station?.subtitle ?? "Live radio") : radio.displayArtist
        }
    }

    private var isPlaying: Bool {
        active == .radio ? radio.state == .playing : player.isPlaying
    }

    private var canNext: Bool {
        active == .radio ? radio.canGoNext : player.canGoNext
    }

    private var canPrevious: Bool {
        active == .radio ? radio.canGoPrevious : player.canGoPrevious
    }

    private func time(_ seconds: Double) -> String {
        guard seconds.isFinite, seconds >= 0 else { return "0:00" }
        let value = Int(seconds.rounded())
        return String(format: "%d:%02d", value / 60, value % 60)
    }
}
