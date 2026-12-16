// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "LumaLocal",
    platforms: [.macOS(.v14), .iOS(.v17)],
    targets: [.executableTarget(name: "LumaLocal", path: "LumaLocal")]
)
