// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "Rangpix",
    platforms: [
        .iOS(.v17),
        .macOS(.v14),
    ],
    products: [
        .library(name: "RangpixCore", targets: ["RangpixCore"]),
    ],
    targets: [
        .target(
            name: "RangpixCore",
            path: "Sources/RangpixCore"
        ),
        .testTarget(
            name: "RangpixCoreTests",
            dependencies: ["RangpixCore"],
            path: "Tests/RangpixCoreTests"
        ),
    ]
)
