import SwiftUI
import FaderCore

struct RadioStationView: View {
    let station: RadioStation
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var radio: RadioController
    @Environment(\.dismiss) private var dismiss

    @State private var showEditor = false
    @State private var showDelete = false
    @State private var showUpNext = false
    @State private var moreStations: [RadioStation] = []
    @State private var isLoadingMore = false

    private var isCurrent: Bool { radio.station?.id == station.id }
    private var isPlaying: Bool { isCurrent && radio.state == .playing }
    private var state: RadioPlaybackState { isCurrent ? radio.state : .idle }
    private var displayStation: RadioStation {
        isCurrent ? (radio.station ?? station) : station
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 16) {
                header
                if isCurrent {
                    nowPlayingCard
                    transportCard
                }
                factsCard
                if !displayStation.description.isEmpty {
                    FaderCard {
                        VStack(alignment: .leading, spacing: 7) {
                            Text("ABOUT")
                                .font(.system(size: 10, weight: .bold))
                                .tracking(0.7)
                                .foregroundStyle(FaderTheme.textTertiary)
                            Text(displayStation.description)
                                .font(.system(size: 12))
                                .foregroundStyle(FaderTheme.textSecondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                        .padding(14)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }
                moreFromCountry
                if !displayStation.manual {
                    Text("Directory data from Radio Browser. Fader plays only secure HTTPS streams.")
                        .font(.system(size: 9))
                        .foregroundStyle(FaderTheme.textTertiary)
                        .frame(maxWidth: .infinity)
                        .padding(.bottom, 20)
                } else {
                    Text("Custom station · stored on this iPhone")
                        .font(.system(size: 9))
                        .foregroundStyle(FaderTheme.textTertiary)
                        .frame(maxWidth: .infinity)
                        .padding(.bottom, 20)
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 6)
        }
        .background(FaderTheme.background.ignoresSafeArea())
        .navigationTitle(displayStation.name)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button { showUpNext = true } label: { Label("Up Next", systemImage: "list.bullet") }
                    if let homepage = RadioIdentifiers.homepage(displayStation) {
                        Link(destination: homepage) {
                            Label("Open Homepage", systemImage: "safari")
                        }
                    }
                    if displayStation.manual {
                        Divider()
                        Button { showEditor = true } label: { Label("Edit Station", systemImage: "pencil") }
                        Button(role: .destructive) { showDelete = true } label: {
                            Label("Delete Station", systemImage: "trash")
                        }
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                        .foregroundStyle(FaderTheme.textSecondary)
                }
                .accessibilityLabel("Station actions")
            }
        }
        .sheet(isPresented: $showEditor) {
            StationEditorView(station: displayStation)
        }
        .sheet(isPresented: $showUpNext) {
            UpNextSheet()
        }
        .alert("Delete Station?", isPresented: $showDelete) {
            Button("Delete", role: .destructive) {
                radio.removeCustomStation(station)
                app.showToast("Station removed.", symbol: "trash")
                dismiss()
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("\(station.name) will be removed from My Stations. Favorites and Recently Played entries are kept.")
        }
        .task(id: station.id) {
            await loadMore()
        }
    }

    private var header: some View {
        VStack(spacing: 12) {
            HStack(alignment: .top, spacing: 14) {
                RadioLogoView(station: displayStation, size: 100, corner: 18)
                    .shadow(color: .black.opacity(0.12), radius: 10, y: 4)
                VStack(alignment: .leading, spacing: 5) {
                    HStack(spacing: 6) {
                        Text(displayStation.name)
                            .font(.system(size: 21, weight: .bold, design: .rounded))
                            .foregroundStyle(FaderTheme.textPrimary)
                            .lineLimit(2)
                        if displayStation.isHLSStream {
                            Text("HLS")
                                .font(.system(size: 8, weight: .bold))
                                .foregroundStyle(FaderTheme.textSecondary)
                                .padding(.horizontal, 4)
                                .padding(.vertical, 2)
                                .background(FaderTheme.controlFill, in: RoundedRectangle(cornerRadius: 3))
                        }
                    }
                    if !displayStation.subtitle.isEmpty {
                        Text(displayStation.subtitle)
                            .font(.system(size: 11))
                            .foregroundStyle(FaderTheme.textSecondary)
                            .lineLimit(2)
                    }
                    HStack(spacing: 7) {
                        LiveBadge(playing: isPlaying)
                        if isCurrent {
                            Text(state.label)
                                .font(.system(size: 9, weight: .semibold))
                                .foregroundStyle(state == .error ? FaderTheme.danger : FaderTheme.textTertiary)
                        } else {
                            Text(displayStation.qualityLabel)
                                .font(.system(size: 9))
                                .foregroundStyle(FaderTheme.textTertiary)
                        }
                    }
                    .padding(.top, 2)
                }
                Spacer(minLength: 0)
            }

            HStack(spacing: 10) {
                Button {
                    Haptic.tap()
                    togglePlay()
                } label: {
                    HStack(spacing: 7) {
                        Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                        Text(isPlaying ? "Pause" : "Listen")
                    }
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                    .background(FaderTheme.accentGradient, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .shadow(color: FaderTheme.accent.opacity(0.3), radius: 8, y: 3)
                }
                .buttonStyle(.plain)
                Button {
                    Haptic.tap()
                    let nowFavorite = radio.toggleFavorite(displayStation)
                    app.showToast(nowFavorite ? "Added to Favorites." : "Removed from Favorites.",
                                  symbol: nowFavorite ? "heart.fill" : "heart")
                } label: {
                    Image(systemName: radio.isFavorite(displayStation) ? "heart.fill" : "heart")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(radio.isFavorite(displayStation) ? FaderTheme.danger : FaderTheme.textSecondary)
                        .frame(width: 46, height: 44)
                        .background(FaderTheme.card, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .buttonStyle(.plain)
                AirPlayRouteButton()
                    .frame(width: 44, height: 44)
                    .background(FaderTheme.card, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
        }
    }

    private var nowPlayingCard: some View {
        FaderCard {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 6) {
                    LiveBadge(playing: state == .playing)
                    Text(state == .error ? "STREAM ERROR" : "NOW PLAYING")
                        .font(.system(size: 9, weight: .bold))
                        .tracking(0.7)
                        .foregroundStyle(state == .error ? FaderTheme.danger : FaderTheme.textTertiary)
                    Spacer()
                }
                Text(radio.displayTitle)
                    .font(.system(size: 17, weight: .semibold, design: .rounded))
                    .foregroundStyle(FaderTheme.textPrimary)
                    .lineLimit(2)
                Text(radio.displayArtist)
                    .font(.system(size: 12))
                    .foregroundStyle(FaderTheme.textSecondary)
                    .lineLimit(1)
                if let message = radio.errorMessage {
                    Text(message)
                        .font(.system(size: 10))
                        .foregroundStyle(FaderTheme.danger)
                        .padding(.top, 2)
                }
                if state == .reconnecting {
                    HStack(spacing: 7) {
                        ProgressView().controlSize(.small)
                        Text("Reconnecting automatically…")
                            .font(.system(size: 10))
                            .foregroundStyle(FaderTheme.textTertiary)
                    }
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var transportCard: some View {
        FaderCard {
            VStack(spacing: 12) {
                TransportControls(
                    isPlaying: isPlaying,
                    canNext: radio.canGoNext,
                    canPrevious: radio.canGoPrevious,
                    onPrevious: { radio.previous() },
                    onPlay: { radio.togglePlayPause() },
                    onNext: { radio.next() },
                    large: true
                )
                FaderDivider()
                HStack(spacing: 10) {
                    Image(systemName: "dot.radiowaves.left.and.right")
                        .foregroundStyle(FaderTheme.textTertiary)
                    VolumeControl(value: Binding(get: { radio.volume },
                                                 set: { radio.volume = $0 }))
                    Button { showUpNext = true } label: {
                        Image(systemName: "list.bullet")
                            .font(.system(size: 15, weight: .medium))
                            .foregroundStyle(FaderTheme.textSecondary)
                            .frame(width: 30, height: 30)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Up Next")
                }
                .padding(.horizontal, 14)
                .padding(.bottom, 12)
            }
            .padding(.top, 13)
        }
    }

    private var factsCard: some View {
        FaderCard {
            VStack(spacing: 0) {
                if !displayStation.countryName.isEmpty {
                    factRow(icon: "globe", title: "Country", value: displayStation.countryName)
                    FaderDivider()
                }
                if !displayStation.genreLabel.isEmpty {
                    factRow(icon: "guitars", title: "Genre", value: displayStation.genreLabel)
                    FaderDivider()
                }
                factRow(icon: "waveform", title: "Stream",
                        value: displayStation.qualityLabel.isEmpty ? "HTTPS stream" : displayStation.qualityLabel)
                FaderDivider()
                factRow(icon: "lock.shield", title: "Security", value: "HTTPS · verified")
                if let homepage = RadioIdentifiers.homepage(displayStation) {
                    FaderDivider()
                    HStack {
                        Image(systemName: "safari")
                            .foregroundStyle(FaderTheme.textSecondary)
                            .frame(width: 22)
                        Text("Homepage")
                            .font(.system(size: 12))
                            .foregroundStyle(FaderTheme.textSecondary)
                        Spacer()
                        Link("Open", destination: homepage)
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(FaderTheme.accent)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                }
            }
        }
    }

    private func factRow(icon: String, title: String, value: String) -> some View {
        HStack(spacing: 9) {
            Image(systemName: icon)
                .font(.system(size: 12))
                .foregroundStyle(FaderTheme.textSecondary)
                .frame(width: 22)
            Text(title)
                .font(.system(size: 12))
                .foregroundStyle(FaderTheme.textSecondary)
            Spacer()
            Text(value)
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(FaderTheme.textPrimary)
                .multilineTextAlignment(.trailing)
                .lineLimit(2)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
    }

    private var moreFromCountry: some View {
        Group {
            if !displayStation.countryCode.isEmpty, !moreStations.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        FaderSectionHeader(title: "More from \(displayStation.countryName)")
                        Spacer()
                        NavigationLink(value: RadioRoute.list(.country(
                            code: displayStation.countryCode,
                            name: displayStation.countryName,
                            count: 0
                        ))) {
                            Text("See all")
                                .font(.system(size: 11, weight: .semibold))
                                .foregroundStyle(FaderTheme.accent)
                        }
                    }
                    FaderCard {
                        ForEach(Array(moreStations.prefix(6).enumerated()), id: \.element.id) { index, other in
                            HStack(spacing: 9) {
                                Button {
                                    app.radioPath.append(.station(other))
                                } label: {
                                    HStack(spacing: 9) {
                                        RadioLogoView(station: other, size: 36, corner: 8)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(other.name)
                                                .font(.system(size: 12, weight: .medium))
                                                .foregroundStyle(FaderTheme.textPrimary)
                                                .lineLimit(1)
                                            Text(other.genreLabel)
                                                .font(.system(size: 9))
                                                .foregroundStyle(FaderTheme.textTertiary)
                                                .lineLimit(1)
                                        }
                                        Spacer()
                                    }
                                }
                                .buttonStyle(.plain)
                                Button {
                                    radio.play(other, origin: .country)
                                } label: {
                                    Image(systemName: radio.station?.id == other.id && isPlaying
                                          ? "pause.circle.fill" : "play.circle")
                                        .font(.system(size: 19))
                                        .foregroundStyle(FaderTheme.textSecondary)
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            if index < min(6, moreStations.count) - 1 { FaderDivider() }
                        }
                    }
                }
            } else if isLoadingMore {
                ProgressView().tint(FaderTheme.accent)
                    .frame(maxWidth: .infinity)
            }
        }
    }

    private func togglePlay() {
        if isCurrent {
            radio.togglePlayPause()
        } else {
            radio.play(displayStation, origin: .other)
        }
        app.presentation = .radio
        app.selectedTab = .radio
    }

    private func loadMore() async {
        guard !displayStation.countryCode.isEmpty else { return }
        isLoadingMore = true
        defer { isLoadingMore = false }
        do {
            let result = try await radio.client.search(RadioQuery(
                countryCode: displayStation.countryCode, pageSize: 10
            ))
            moreStations = result.filter { $0.id != displayStation.id }
        } catch {
            moreStations = []
        }
    }
}
