import SwiftUI
import FaderCore

struct StationEditorView: View {
    @EnvironmentObject private var radio: RadioController
    @Environment(\.dismiss) private var dismiss

    private let existing: RadioStation?
    @State private var name: String
    @State private var url: String
    @State private var favicon: String
    @State private var country: String
    @State private var genre: String
    @State private var notes: String
    @State private var testResult: StreamTestResult?
    @State private var isTesting = false
    @State private var errorMessage: String?

    init(station: RadioStation? = nil) {
        self.existing = station
        _name = State(initialValue: station?.name ?? "")
        _url = State(initialValue: station?.url ?? "")
        _favicon = State(initialValue: station?.faviconURL ?? "")
        _country = State(initialValue: station?.countryName ?? "")
        _genre = State(initialValue: station?.tags.joined(separator: ", ") ?? "")
        _notes = State(initialValue: station?.description ?? "")
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Station") {
                    TextField("Name", text: $name)
                        .textInputAutocapitalization(.words)
                    TextField("https://stream.example/live", text: $url)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                    TextField("Logo URL (optional)", text: $favicon)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                }

                Section("Details") {
                    TextField("Country (optional)", text: $country)
                    TextField("Genres, separated by commas", text: $genre)
                    TextField("Notes (optional)", text: $notes, axis: .vertical)
                        .lineLimit(2...5)
                }

                Section {
                    Button {
                        Task { await test() }
                    } label: {
                        HStack {
                            if isTesting {
                                ProgressView().controlSize(.small)
                            } else {
                                Image(systemName: "waveform.path.ecg")
                            }
                            Text(isTesting ? "Checking stream…" : "Check Stream")
                        }
                    }
                    .disabled(isTesting || url.trimmingCharacters(in: .whitespaces).isEmpty)
                    if let result = testResult {
                        HStack(alignment: .top, spacing: 8) {
                            Image(systemName: result.ok ? "checkmark.circle.fill" : "xmark.circle.fill")
                                .foregroundStyle(result.ok ? FaderTheme.accent : FaderTheme.danger)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(result.ok ? "Stream answered" : "Stream unavailable")
                                    .font(.system(size: 12, weight: .semibold))
                                Text(result.detail)
                                    .font(.system(size: 10))
                                    .foregroundStyle(FaderTheme.textSecondary)
                                if let type = result.contentType, !type.isEmpty {
                                    Text(type)
                                        .font(.system(size: 9))
                                        .foregroundStyle(FaderTheme.textTertiary)
                                }
                            }
                        }
                    }
                    if let errorMessage {
                        Text(errorMessage)
                            .font(.system(size: 11))
                            .foregroundStyle(FaderTheme.danger)
                    }
                } footer: {
                    Text("Fader accepts HTTPS streams only. Logo URLs must also be HTTPS.")
                }
            }
            .navigationTitle(existing == nil ? "Add Station" : "Edit Station")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") { save() }
                        .fontWeight(.semibold)
                        .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty
                                  || url.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }

    private func test() async {
        isTesting = true
        testResult = nil
        testResult = await RadioTester.test(url)
        isTesting = false
    }

    private func save() {
        errorMessage = nil
        let result: Result<RadioStation, RadioStoreError>
        if let existing {
            result = radio.updateCustomStation(
                id: existing.id, name: name, url: url,
                faviconURL: favicon.isEmpty ? nil : favicon,
                country: country, genre: genre, description: notes
            )
        } else {
            result = radio.addCustomStation(
                name: name, url: url,
                faviconURL: favicon.isEmpty ? nil : favicon,
                country: country, genre: genre, description: notes
            )
        }
        switch result {
        case .success(let station):
            Haptic.success()
            if let session = radio.activeList, session.station?.id == station.id {
                radio.select(station)
            }
            dismiss()
        case .failure(let error):
            errorMessage = error.localizedDescription
        }
    }
}
