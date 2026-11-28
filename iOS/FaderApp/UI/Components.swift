import SwiftUI
import UIKit
import AVKit
import FaderCore

// MARK: - Artwork

struct ArtworkView: View {
    let track: Track?
    var size: CGFloat = 48
    var corner: CGFloat = 9

    var body: some View {
        Group {
            if let image = ArtworkStore.shared.image(forKey: track?.artworkKey) {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else {
                placeholder
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .strokeBorder(Color.black.opacity(0.06), lineWidth: 0.5)
        )
    }

    private var placeholder: some View {
        ZStack {
            LinearGradient(
                colors: [FaderTheme.accent.opacity(0.82), FaderTheme.accentDeep.opacity(0.75)],
                startPoint: .topLeading, endPoint: .bottomTrailing
            )
            Image(systemName: track == nil ? "music.note" : "music.note")
                .font(.system(size: max(12, size * 0.32), weight: .medium))
                .foregroundStyle(.white.opacity(0.9))
        }
    }
}

struct RadioLogoView: View {
    let station: RadioStation
    var size: CGFloat = 48
    var corner: CGFloat = 10
    @State private var image: UIImage?

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else {
                Image("RadioFallback")
                    .resizable()
                    .scaledToFill()
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: corner, style: .continuous)
                .strokeBorder(Color.black.opacity(0.07), lineWidth: 0.5)
        )
        .task(id: station.id) {
            if let data = await RadioLogoService.shared.logoData(for: station) {
                image = UIImage(data: data)
            }
        }
    }
}

struct FaderMark: View {
    var size: CGFloat = 30
    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: size * 0.24, style: .continuous)
                .fill(FaderTheme.accentGradient)
            Image(systemName: "waveform")
                .font(.system(size: size * 0.48, weight: .bold))
                .foregroundStyle(.white)
        }
        .frame(width: size, height: size)
        .shadow(color: FaderTheme.accent.opacity(0.28), radius: size * 0.18, y: size * 0.08)
    }
}

// MARK: - Rows

struct TrackRow: View {
    let track: Track
    var isCurrent = false
    var isPlaying = false
    var showArtwork = true
    var isFavorite = false
    var onPlay: () -> Void
    var onAddToQueue: (() -> Void)?
    var onAddToPlaylist: (() -> Void)?
    var onGoTo: (() -> Void)?
    var onRemove: (() -> Void)?
    var onFavorite: (() -> Void)?

    var body: some View {
        HStack(spacing: 11) {
            if showArtwork {
                ArtworkView(track: track, size: 44)
            }
            VStack(alignment: .leading, spacing: 3) {
                Text(track.title)
                    .font(.system(size: 14, weight: isCurrent ? .semibold : .medium))
                    .foregroundStyle(isCurrent ? FaderTheme.accent : FaderTheme.textPrimary)
                    .lineLimit(1)
                Text(track.artist.isEmpty ? "Unknown artist" : track.artist)
                    .font(.system(size: 12))
                    .foregroundStyle(FaderTheme.textSecondary)
                    .lineLimit(1)
            }
            Spacer(minLength: 8)
            Text(format(track.duration))
                .font(.system(size: 11, weight: .medium).monospacedDigit())
                .foregroundStyle(FaderTheme.textTertiary)
            if let onFavorite {
                Button(action: {
                    Haptic.tap()
                    onFavorite()
                }) {
                    Image(systemName: isFavorite ? "heart.fill" : "heart")
                        .font(.system(size: 16, weight: .medium))
                        .foregroundStyle(isFavorite ? FaderTheme.danger : FaderTheme.textTertiary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(isFavorite ? "Remove from favorites" : "Add to favorites")
            }
            Button(action: {
                Haptic.tap()
                onPlay()
            }) {
                Image(systemName: isCurrent && isPlaying ? "pause.circle.fill" : "play.circle")
                    .font(.system(size: 21))
                    .foregroundStyle(isCurrent ? FaderTheme.accent : FaderTheme.textSecondary)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isCurrent && isPlaying ? "Pause" : "Play \(track.title)")
        }
        .padding(.vertical, 6)
        .contentShape(Rectangle())
        .contextMenu {
            Button {
                onPlay()
            } label: { Label("Play", systemImage: "play.fill") }
            if let onAddToQueue {
                Button { onAddToQueue() } label: { Label("Add to Queue", systemImage: "text.badge.plus") }
            }
            if let onAddToPlaylist {
                Button { onAddToPlaylist() } label: { Label("Add to Playlist", systemImage: "music.note.list") }
            }
            if let onGoTo {
                Button { onGoTo() } label: { Label("Go to Playing", systemImage: "play.circle") }
            }
            if let onFavorite {
                Button { onFavorite() } label: {
                    Label(isFavorite ? "Remove from Favorites" : "Add to Favorites",
                          systemImage: isFavorite ? "heart.slash" : "heart")
                }
            }
            if let onRemove {
                Divider()
                Button(role: .destructive) { onRemove() } label: { Label("Remove", systemImage: "minus.circle") }
            }
        }
        .accessibilityElement(children: .combine)
    }

    private func format(_ seconds: Double) -> String {
        guard seconds.isFinite, seconds > 0 else { return "--:--" }
        let total = Int(seconds.rounded())
        return String(format: "%d:%02d", total / 60, total % 60)
    }
}

struct RadioRow: View {
    let station: RadioStation
    var isCurrent = false
    var isPlaying = false
    var isFavorite = false
    var onOpen: () -> Void
    var onPlay: () -> Void
    var onFavorite: () -> Void

    var body: some View {
        HStack(spacing: 11) {
            Button(action: onOpen) {
                HStack(spacing: 11) {
                    RadioLogoView(station: station, size: 46)
                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 6) {
                            Text(station.name)
                                .font(.system(size: 14, weight: isCurrent ? .semibold : .medium))
                                .foregroundStyle(isCurrent ? FaderTheme.accent : FaderTheme.textPrimary)
                                .lineLimit(1)
                            if station.isHLSStream {
                                Text("HLS")
                                    .font(.system(size: 8, weight: .bold))
                                    .foregroundStyle(FaderTheme.textSecondary)
                                    .padding(.horizontal, 4)
                                    .padding(.vertical, 2)
                                    .background(FaderTheme.controlFill, in: RoundedRectangle(cornerRadius: 3))
                            }
                        }
                        Text(station.subtitle.isEmpty ? "Radio station" : station.subtitle)
                            .font(.system(size: 12))
                            .foregroundStyle(FaderTheme.textSecondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 6)
                }
            }
            .buttonStyle(.plain)
            Button(action: {
                Haptic.tap()
                onFavorite()
            }) {
                Image(systemName: isFavorite ? "heart.fill" : "heart")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(isFavorite ? FaderTheme.danger : FaderTheme.textTertiary)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isFavorite ? "Remove favorite" : "Add favorite")
            Button(action: {
                Haptic.tap()
                onPlay()
            }) {
                Image(systemName: isCurrent && isPlaying ? "pause.circle.fill" : "play.circle")
                    .font(.system(size: 21))
                    .foregroundStyle(isCurrent ? FaderTheme.accent : FaderTheme.textSecondary)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isCurrent && isPlaying ? "Pause" : "Play \(station.name)")
        }
        .padding(.vertical, 6)
        .contentShape(Rectangle())
        .contextMenu {
            Button { onOpen() } label: { Label("Station Page", systemImage: "dot.radiowaves.left.and.right") }
            Button { onPlay() } label: { Label("Play Station", systemImage: "play.fill") }
            Button { onFavorite() } label: {
                Label(isFavorite ? "Remove Favorite" : "Add to Favorites", systemImage: isFavorite ? "heart.slash" : "heart")
            }
        }
    }
}

struct SourceToggle: View {
    @Binding var source: PresentationSource

    var body: some View {
        HStack(spacing: 3) {
            segment(.music, title: "Music", symbol: "music.note")
            segment(.radio, title: "Radio", symbol: "dot.radiowaves.left.and.right")
        }
        .padding(3)
        .background(FaderTheme.controlFill, in: Capsule())
        .frame(maxWidth: 260)
    }

    private func segment(_ value: PresentationSource, title: String, symbol: String) -> some View {
        Button {
            Haptic.select()
            source = value
        } label: {
            HStack(spacing: 5) {
                Image(systemName: symbol)
                    .font(.system(size: 11, weight: .semibold))
                Text(title)
                    .font(.system(size: 12, weight: .semibold))
            }
            .foregroundStyle(source == value ? .white : FaderTheme.textSecondary)
            .padding(.horizontal, 13)
            .padding(.vertical, 7)
            .background {
                if source == value {
                    Capsule().fill(FaderTheme.accentGradient)
                }
            }
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Transport

struct TransportControls: View {
    var isPlaying: Bool
    var canNext = true
    var canPrevious = true
    var shuffleOn = false
    var repeatMode: RepeatMode = .off
    var onShuffle: (() -> Void)?
    var onPrevious: () -> Void
    var onPlay: () -> Void
    var onNext: () -> Void
    var onRepeat: (() -> Void)?
    var large = true

    var body: some View {
        HStack(spacing: large ? 22 : 16) {
            if let onShuffle {
                Button(action: onShuffle) {
                    Image(systemName: "shuffle")
                        .font(.system(size: large ? 17 : 14, weight: .semibold))
                        .foregroundStyle(shuffleOn ? FaderTheme.accent : FaderTheme.textTertiary)
                }
                .buttonStyle(FaderIconButtonStyle())
                .accessibilityLabel("Shuffle")
            }
            Button(action: onPrevious) {
                Image(systemName: "backward.fill")
                    .font(.system(size: large ? 21 : 16))
                    .foregroundStyle(canPrevious ? FaderTheme.textPrimary : FaderTheme.textTertiary.opacity(0.4))
                    .frame(width: large ? 38 : 30, height: large ? 38 : 30)
            }
            .buttonStyle(FaderIconButtonStyle())
            .disabled(!canPrevious)
            .accessibilityLabel("Previous")

            Button(action: {
                Haptic.tap()
                onPlay()
            }) {
                Image(systemName: isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: large ? 24 : 18, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: large ? 62 : 46, height: large ? 62 : 46)
                    .background(FaderTheme.accentGradient, in: Circle())
                    .shadow(color: FaderTheme.accent.opacity(0.35), radius: 12, y: 5)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isPlaying ? "Pause" : "Play")

            Button(action: onNext) {
                Image(systemName: "forward.fill")
                    .font(.system(size: large ? 21 : 16))
                    .foregroundStyle(canNext ? FaderTheme.textPrimary : FaderTheme.textTertiary.opacity(0.4))
                    .frame(width: large ? 38 : 30, height: large ? 38 : 30)
            }
            .buttonStyle(FaderIconButtonStyle())
            .disabled(!canNext)
            .accessibilityLabel("Next")

            if let onRepeat {
                Button(action: onRepeat) {
                    Image(systemName: repeatMode.symbol)
                        .font(.system(size: large ? 17 : 14, weight: .semibold))
                        .foregroundStyle(repeatMode != .off ? FaderTheme.accent : FaderTheme.textTertiary)
                }
                .buttonStyle(FaderIconButtonStyle())
                .accessibilityLabel(repeatMode.label)
            }
        }
    }
}

struct SeekBar: View {
    let elapsed: Double
    let duration: Double
    let onSeek: (Double) -> Void
    @State private var dragValue: Double?

    var body: some View {
        VStack(spacing: 6) {
            Slider(
                value: Binding(
                    get: { dragValue ?? min(max(0, elapsed), max(duration, 0.1)) },
                    set: { dragValue = $0 }
                ),
                in: 0...max(duration, 0.1),
                onEditingChanged: { editing in
                    if !editing {
                        if let value = dragValue { onSeek(value) }
                        dragValue = nil
                    }
                }
            )
            .tint(FaderTheme.accent)
            .disabled(duration <= 0)
            HStack {
                Text(time(dragValue ?? elapsed))
                Spacer()
                Text("-" + time(max(0, duration - (dragValue ?? elapsed))))
            }
            .font(.system(size: 10, weight: .medium).monospacedDigit())
            .foregroundStyle(FaderTheme.textTertiary)
        }
    }

    private func time(_ seconds: Double) -> String {
        guard seconds.isFinite, seconds >= 0 else { return "0:00" }
        let value = Int(seconds.rounded())
        return String(format: "%d:%02d", value / 60, value % 60)
    }
}

struct VolumeControl: View {
    @Binding var value: Double
    var muted = false
    var onMute: (() -> Void)?

    var body: some View {
        HStack(spacing: 9) {
            if let onMute {
                Button(action: onMute) {
                    Image(systemName: muted || value <= 0 ? "speaker.slash.fill" : "speaker.wave.2.fill")
                        .font(.system(size: 14))
                        .foregroundStyle(FaderTheme.textSecondary)
                        .frame(width: 22)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(muted ? "Unmute" : "Mute")
            } else {
                Image(systemName: value <= 0 ? "speaker.slash.fill" : "speaker.wave.2.fill")
                    .font(.system(size: 14))
                    .foregroundStyle(FaderTheme.textSecondary)
                    .frame(width: 22)
            }
            Slider(value: $value, in: 0...1)
                .tint(FaderTheme.accent)
            Text("\(Int((muted ? 0 : value) * 100))%")
                .font(.system(size: 10, weight: .medium).monospacedDigit())
                .foregroundStyle(FaderTheme.textTertiary)
                .frame(width: 34, alignment: .trailing)
        }
    }
}

struct AirPlayRouteButton: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let view = AVRoutePickerView()
        view.tintColor = UIColor(FaderTheme.textSecondary)
        view.activeTintColor = UIColor(FaderTheme.accent)
        view.prioritizesVideoDevices = false
        return view
    }

    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}

// MARK: - Selection / playlists

struct PlaylistPickerSheet: View {
    @EnvironmentObject private var app: AppState
    @Environment(\.dismiss) private var dismiss
    let tracks: [Track]
    @State private var newName = ""
    @State private var showingNew = false

    var body: some View {
        NavigationStack {
            List {
                if app.playlistItems.isEmpty {
                    ContentUnavailableView("No Playlists", systemImage: "music.note.list",
                                           description: Text("Create a playlist to collect these songs."))
                } else {
                    ForEach(app.playlistItems) { playlist in
                        Button {
                            add(playlist)
                        } label: {
                            HStack {
                                Image(systemName: "music.note.list")
                                    .foregroundStyle(FaderTheme.accent)
                                VStack(alignment: .leading) {
                                    Text(playlist.name)
                                        .foregroundStyle(FaderTheme.textPrimary)
                                    Text("\(playlist.trackPaths.count) songs")
                                        .font(.caption)
                                        .foregroundStyle(FaderTheme.textSecondary)
                                }
                                Spacer()
                                Image(systemName: "plus.circle")
                                    .foregroundStyle(FaderTheme.accent)
                            }
                        }
                    }
                }
                Section {
                    Button {
                        showingNew = true
                    } label: {
                        Label("New Playlist", systemImage: "plus")
                    }
                }
            }
            .navigationTitle("Add to Playlist")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
            .alert("New Playlist", isPresented: $showingNew) {
                TextField("Playlist name", text: $newName)
                Button("Create") {
                    if let playlist = app.createPlaylist(name: newName) {
                        add(playlist)
                    }
                }
                Button("Cancel", role: .cancel) { newName = "" }
            }
        }
        .presentationDetents([.medium, .large])
    }

    private func add(_ playlist: FaderPlaylist) {
        let added = app.addToPlaylist(playlist.id, tracks: tracks)
        app.showToast(added > 0 ? "Added \(added) to \(playlist.name)." : "Already in \(playlist.name).",
                      symbol: added > 0 ? "checkmark.circle" : "info.circle")
        Haptic.success()
        dismiss()
    }
}

struct PlaylistNameAlert: ViewModifier {
    @Binding var isPresented: Bool
    @Binding var name: String
    let title: String
    let onSave: () -> Void

    func body(content: Content) -> some View {
        content.alert(title, isPresented: $isPresented) {
            TextField("Playlist name", text: $name)
            Button("Save", action: onSave)
            Button("Cancel", role: .cancel) {}
        }
    }
}

extension View {
    func playlistNameAlert(isPresented: Binding<Bool>, name: Binding<String>, title: String,
                           onSave: @escaping () -> Void) -> some View {
        modifier(PlaylistNameAlert(isPresented: isPresented, name: name, title: title, onSave: onSave))
    }
}

struct CountBadge: View {
    let count: Int
    var body: some View {
        Text("\(count)")
            .font(.system(size: 10, weight: .semibold).monospacedDigit())
            .foregroundStyle(FaderTheme.textSecondary)
            .padding(.horizontal, 6)
            .padding(.vertical, 3)
            .background(FaderTheme.controlFill, in: Capsule())
    }
}
