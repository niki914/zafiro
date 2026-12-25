// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "ZafiroCore",
    platforms: [
        .iOS(.v18),
        .macOS(.v15),
    ],
    products: [
        .library(
            name: "ZafiroCore",
            targets: ["ZafiroCore"]
        ),
    ],
    targets: [
        .binaryTarget(
            name: "ZafiroCore",
            path: "build/XCFrameworks/debug/ZafiroCore.xcframework"
        ),
        .testTarget(
            name: "ZafiroCoreSwiftTests",
            dependencies: ["ZafiroCore"],
            path: "swiftTests"
        ),
    ]
)
