import SwiftUI
import UniformTypeIdentifiers
import FaderCore

struct SettingsView: View {
    @EnvironmentObject private var app: AppState
    @EnvironmentObject private var player: FaderPlayer
    @EnvironmentObject private var radio: RadioController
    @EnvironmentObject private var library: LibraryManager
    @Environment(\.dismiss) private var dismiss

    @State private var showFolderPicker = false

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 18) {
                    FaderSectionHeader(title: "Appearance")
                    FaderCard {
                        HStack(spacing: 8) {
                            ForEach(FaderAppearance.allCases) { mode in
                                Button {
                                    Haptic.select()
                                    app.setAppearance(mode)
                                } label: {
                                    VStack(spacing: 7) {
                                        Image(systemName: mode.symbol)
                                            .font(.system(size: 18, weight: .medium))
                                        Text(mode.title)
                                            .font(.system(size: 11, weight: .semibold))
                                        Text(mode.subtitle)
                                            .font(.system(size: 9))
                                            .foregroundStyle(FaderTheme.textTertiary)
                                            .lineLimit(1)
                                    }
                                    .foregroundStyle(app.appearance == mode ? FaderTheme.accent : FaderTheme.textSecondary)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 12)
                                    .background(
                                        app.appearance == mode ? FaderTheme.accent.opacity(0.1) : FaderTheme.field,
                                        in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                                    )
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                                            .strokeBorder(app.appearance == mode ? FaderTheme.accent.opacity(0.5) : Color.clear,
                                                          lineWidth: 1)
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(10)
                    }

                    FaderSectionHeader(title: "Playback")
                    FaderCard {
                        VStack(alignment: .leading, spacing: 10) {
                            HStack {
                                Label("Crossfade", systemImage: "arrow.left.arrow.right")
                                    .font(.system(size: 13, weight: .medium))
                                    .foregroundStyle(FaderTheme.textPrimary)
                                Spacer()
                                Text(String(format: "%.1f s", player.crossfade))
                                    .font(.system(size: 11, weight: .medium).monospacedDigit())
                                    .foregroundStyle(FaderTheme.textSecondary)
                            }
                            Slider(
                                value: Binding(get: { player.crossfade },
                                               set: { player.setCrossfade($0) }),
                                in: 0...10, step: 0.5
                            )
                            .tint(FaderTheme.accent)
                            Text("The next song starts before the current one ends.")
                                .font(.system(size: 10))
                                .foregroundStyle(FaderTheme.textTertiary)
                        }
                        .padding(14)
                        FaderDivider()
                        settingsRow(icon: "speaker.wave.2", title: "Music volume",
                                    trailing: "\(Int(player.volume * 100))%")
                        FaderDivider()
                        settingsRow(icon: "dot.radiowaves.left.and.right", title: "Radio volume",
                                    trailing: "\(Int(radio.volume * 100))%")
                    }

                    FaderSectionHeader(title: "Radio")
                    FaderCard {
                        Toggle(isOn: Binding(get: { radio.liveMetadataEnabled },
                                             set: { radio.liveMetadataEnabled = $0 })) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Live song metadata")
                                    .font(.system(size: 13, weight: .medium))
                                    .foregroundStyle(FaderTheme.textPrimary)
                                Text("Show ICY and HLS titles while listening.")
                                    .font(.system(size: 10))
                                    .foregroundStyle(FaderTheme.textTertiary)
                            }
                        }
                        .tint(FaderTheme.accent)
                        .padding(14)
                        FaderDivider()
                        HStack {
                            Label("Directory", systemImage: "globe")
                                .font(.system(size: 13, weight: .medium))
                                .foregroundStyle(FaderTheme.textPrimary)
                            Spacer()
                            Link("Radio Browser", destination: URL(string: "https://www.radio-browser.info")!)
                                .font(.system(size: 11, weight: .medium))
                                .foregroundStyle(FaderTheme.accent)
                        }
                        .padding(14)
                        Text("Only HTTPS streams are played. HTTP-only stations are promoted after a secure probe.")
                            .font(.system(size: 10))
                            .foregroundStyle(FaderTheme.textTertiary)
                            .padding(.horizontal, 14)
                            .padding(.bottom, 13)
                    }

                    FaderSectionHeader(title: "Music Folders", actionTitle: "Add") {
                        showFolderPicker = true
                    }
                    FaderCard {
                        if library.folders.isEmpty {
                            HStack {
                                Text("No folders imported.")
                                    .font(.system(size: 12))
                                    .foregroundStyle(FaderTheme.textSecondary)
                                Spacer()
                                Button("Choose Folder") { showFolderPicker = true }
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundStyle(FaderTheme.accent)
                            }
                            .padding(14)
                        } else {
                            ForEach(Array(library.folders.enumerated()), id: \.element.id) { index, folder in
                                HStack(spacing: 10) {
                                    Image(systemName: "folder.fill")
                                        .foregroundStyle(FaderTheme.accent)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(folder.name)
                                            .font(.system(size: 13, weight: .medium))
                                            .foregroundStyle(FaderTheme.textPrimary)
                                        Text("\(library.tracks(for: folder.id).count) songs")
                                            .font(.system(size: 10))
                                            .foregroundStyle(FaderTheme.textTertiary)
                                    }
                                    Spacer()
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 10)
                                if index < library.folders.count - 1 { FaderDivider() }
                            }
                        }
                    }

                    FaderSectionHeader(title: "About")
                    FaderCard {
                        HStack(spacing: 12) {
                            FaderMark(size: 46)
                            VStack(alignment: .leading, spacing: 3) {
                                Text("Fader")
                                    .font(.system(size: 17, weight: .bold, design: .rounded))
                                    .foregroundStyle(FaderTheme.textPrimary)
                                Text("Stage 2 · iPhone")
                                    .font(.system(size: 10, weight: .semibold))
                                    .tracking(0.7)
                                    .foregroundStyle(FaderTheme.textTertiary)
                            }
                            Spacer()
                            Text("\(FaderStorage.appVersion) (\(FaderStorage.build))")
                                .font(.system(size: 11, weight: .medium).monospacedDigit())
                                .foregroundStyle(FaderTheme.textSecondary)
                        }
                        .padding(14)
                        FaderDivider()
                        VStack(alignment: .leading, spacing: 7) {
                            aboutLine("Music engine", "Dual AVAudioPlayer crossfade")
                            aboutLine("Radio engine", "AVPlayer · ICY + HLS metadata")
                            aboutLine("Library", "Security-scoped Files folders")
                            aboutLine("Storage", "On-device · \(FaderStorage.appVersion)")
                        }
                        .padding(14)
                        Text("Fader Stage 2 is a native SwiftUI iPhone companion to Fader 2.0.78 for macOS and Windows. Visual identity and behavior follow the latest macOS source.")
                            .font(.system(size: 10))
                            .foregroundStyle(FaderTheme.textTertiary)
                            .padding(.horizontal, 14)
                            .padding(.bottom, 14)
                    }

                    Text("No account, no tracking. Radio directory data © Radio Browser contributors.")
                        .font(.system(size: 9))
                        .foregroundStyle(FaderTheme.textTertiary)
                        .frame(maxWidth: .infinity)
                        .padding(.bottom, 24)
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
            }
            .background(FaderTheme.background.ignoresSafeArea())
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                        .fontWeight(.semibold)
                }
            }
            .fileImporter(isPresented: $showFolderPicker, allowedContentTypes: [.folder],
                          allowsMultipleSelection: true) { result in
                switch result {
                case .success(let urls):
                    Task { await app.addFolders(urls) }
                case .failure(let error):
                    app.showToast(error.localizedDescription, symbol: "exclamationmark.triangle")
                }
            }
        }
    }

    private func settingsRow(icon: String, title: String, trailing: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon)
                .foregroundStyle(FaderTheme.textSecondary)
                .frame(width: 22)
            Text(title)
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(FaderTheme.textPrimary)
            Spacer()
            Text(trailing)
                .font(.system(size: 11, weight: .medium).monospacedDigit())
                .foregroundStyle(FaderTheme.textSecondary)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
    }

    private func aboutLine(_ title: String, _ value: String) -> some View {
        HStack {
            Text(title)
                .font(.system(size: 11))
                .foregroundStyle(FaderTheme.textSecondary)
            Spacer()
            Text(value)
                .font(.system(size: 10, weight: .medium))
                .foregroundStyle(FaderTheme.textTertiary)
                .multilineTextAlignment(.trailing)
        }
    }
}
