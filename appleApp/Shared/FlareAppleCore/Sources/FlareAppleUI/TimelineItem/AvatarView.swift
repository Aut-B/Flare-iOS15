import SwiftUI
import KotlinSharedUI

public struct AvatarView: View {
    @Environment(\.timelineAppearance.avatarShape) private var avatarShape
    private let data: UiMedia?
    private let avatarShapeOverride: AvatarShape?
    private var initial: Character?

    public init(data: UiMedia?) {
        self.init(data: data, avatarShape: nil)
    }

    init(data: UiMedia?, avatarShape: AvatarShape?) {
        self.data = data
        self.avatarShapeOverride = avatarShape
    }

    init(profile: UiProfile, showsInitial: Bool) {
        self.init(data: profile.avatar)
        if showsInitial && data == nil {
            initial = profile.name.innerText.first { !$0.isWhitespace } ?? profile.handle.normalizedRaw.first ?? "?"
        }
    }

    public init(data: String?, customHeader: [String: String]? = nil) {
        self.data = data.map { UiMediaImage(url: $0, proxy: ProxyRef.Global.shared, headers: customHeader) }
    }

    public var body: some View {
        Group {
            if let initial {
                Text(initial.uppercased())
                    .font(.body.weight(.semibold))
                    .minimumScaleFactor(0.5)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(.secondary.opacity(0.12))
                    .accessibilityHidden(true)
            } else {
                NetworkImage(data: data)
            }
        }
        .clipShape((avatarShapeOverride ?? avatarShape) == .circle ? FlareAnyShape(Circle()) : FlareAnyShape(RoundedRectangle(cornerRadius: 8, style: .continuous)))
    }
}
