// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "OmniQuestCompanion",
    platforms: [
        .macOS(.v13)
    ],
    products: [
        .executable(name: "OmniQuestCompanion", targets: ["OmniQuestCompanion"])
    ],
    targets: [
        .executableTarget(
            name: "OmniQuestCompanion",
            path: "Sources/OmniQuestCompanion",
            swiftSettings: [
                .unsafeFlags(["-parse-as-library"])
            ]
        )
    ]
)
