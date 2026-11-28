import SwiftUI

@main
struct FaderApp: App {
    @StateObject private var app = AppState()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(app)
                .environmentObject(app.player)
                .environmentObject(app.radio)
                .environmentObject(app.library)
                .environmentObject(app.remote)
                .environmentObject(app.favorites)
                .onChange(of: scenePhase) { _, phase in
                    if phase != .active {
                        app.saveState()
                    }
                }
        }
    }
}
