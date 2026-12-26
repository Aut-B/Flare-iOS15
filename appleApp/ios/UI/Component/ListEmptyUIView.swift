import UIKit
import FlareAppleUI

struct TimelineEmptyState: Equatable, Sendable {
    let systemImage: String
    let title: String
    let subtitle: String?

    init(systemImage: String, title: String, subtitle: String? = nil) {
        self.systemImage = systemImage
        self.title = title
        self.subtitle = subtitle
    }

    static var `default`: TimelineEmptyState {
        TimelineEmptyState(
            systemImage: "questionmark.text.page",
            title: String(localized: "list_empty_title"),
            subtitle: nil
        )
    }
}

/// UIKit port of `ListEmptyView`, backed by native `UIContentUnavailableView`.
final class ListEmptyUIView: UIView {
    private let unavailableView: UIContentUnavailableView

    init(state: TimelineEmptyState = .default) {
        self.unavailableView = UIContentUnavailableView(configuration: Self.configuration(for: state))
        super.init(frame: .zero)
        unavailableView.translatesAutoresizingMaskIntoConstraints = false
        addSubview(unavailableView)
        NSLayoutConstraint.activate([
            unavailableView.topAnchor.constraint(equalTo: topAnchor),
            unavailableView.leadingAnchor.constraint(equalTo: leadingAnchor),
            unavailableView.trailingAnchor.constraint(equalTo: trailingAnchor),
            unavailableView.bottomAnchor.constraint(equalTo: bottomAnchor),
        ])
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    func configure(state: TimelineEmptyState) {
        unavailableView.configuration = Self.configuration(for: state)
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    private static func configuration(for state: TimelineEmptyState) -> UIContentUnavailableConfiguration {
        var config = UIContentUnavailableConfiguration.empty()
        config.image = UIImage(systemName: state.systemImage)
        config.text = state.title
        config.secondaryText = state.subtitle
        return config
    }
}
