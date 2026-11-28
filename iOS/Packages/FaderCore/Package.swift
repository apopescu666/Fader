// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "FaderCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [
        .library(name: "FaderCore", targets: ["FaderCore"]),
    ],
    targets: [
        .target(
            name: "FaderCore",
            path: "Sources/FaderCore"
        ),
        .testTarget(
            name: "FaderCoreTests",
            dependencies: ["FaderCore"],
            path: "Tests/FaderCoreTests"
        ),
    ]
)
