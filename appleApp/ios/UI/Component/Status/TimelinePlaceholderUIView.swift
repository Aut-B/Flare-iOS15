import UIKit
import FlareAppleUI

/// UIKit port of `TimelinePlaceholderView` + the `UserLoadingView` row inside
/// it. SwiftUI uses `.redacted(reason: .placeholder)`; we approximate the
/// effect with flat grey bars so the cell size matches a real row.
final class TimelinePlaceholderUIView: UIView, TimelineHeightProviding {
    var preferredContentSizeCategory: UIContentSizeCategory? {
        didSet {
            guard oldValue != preferredContentSizeCategory else { return }
            syncAvatarMetrics()
            invalidateIntrinsicContentSize()
            setNeedsLayout()
        }
    }

    private var avatarWidthConstraint: NSLayoutConstraint?
    private var avatarHeightConstraint: NSLayoutConstraint?

    private var avatarSize: CGFloat {
        AvatarScaleRole.post.scaledSize(for: preferredContentSizeCategory ?? traitCollection.preferredContentSizeCategory)
    }

    private let avatar: UIView = {
        let v = UIView()
        v.backgroundColor = .tertiarySystemFill
        v.layer.cornerRadius = AvatarScaleRole.post.baseSize / 2
        v.translatesAutoresizingMaskIntoConstraints = false
        return v
    }()
    private let nameBar = TimelinePlaceholderUIView.makeBar()
    private let handleBar = TimelinePlaceholderUIView.makeBar()
    private let body: UIView = {
        let v = UIView()
        v.backgroundColor = .tertiarySystemFill
        v.layer.cornerRadius = 6
        v.translatesAutoresizingMaskIntoConstraints = false
        return v
    }()

    private static func makeBar() -> UIView {
        let v = UIView()
        v.backgroundColor = .tertiarySystemFill
        v.layer.cornerRadius = 4
        v.translatesAutoresizingMaskIntoConstraints = false
        return v
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        addSubview(avatar)
        addSubview(nameBar)
        addSubview(handleBar)
        addSubview(body)

        let widthConstraint = avatar.widthAnchor.constraint(equalToConstant: AvatarScaleRole.post.baseSize)
        let heightConstraint = avatar.heightAnchor.constraint(equalToConstant: AvatarScaleRole.post.baseSize)
        avatarWidthConstraint = widthConstraint
        avatarHeightConstraint = heightConstraint

        NSLayoutConstraint.activate([
            avatar.topAnchor.constraint(equalTo: topAnchor),
            avatar.leadingAnchor.constraint(equalTo: leadingAnchor),
            widthConstraint,
            heightConstraint,

            nameBar.topAnchor.constraint(equalTo: avatar.topAnchor, constant: 4),
            nameBar.leadingAnchor.constraint(equalTo: avatar.trailingAnchor, constant: 8),
            nameBar.widthAnchor.constraint(equalToConstant: 120),
            nameBar.heightAnchor.constraint(equalToConstant: 14),

            handleBar.topAnchor.constraint(equalTo: nameBar.bottomAnchor, constant: 6),
            handleBar.leadingAnchor.constraint(equalTo: nameBar.leadingAnchor),
            handleBar.widthAnchor.constraint(equalToConstant: 80),
            handleBar.heightAnchor.constraint(equalToConstant: 10),

            body.topAnchor.constraint(equalTo: avatar.bottomAnchor, constant: 12),
            body.leadingAnchor.constraint(equalTo: leadingAnchor),
            body.trailingAnchor.constraint(equalTo: trailingAnchor),
            body.bottomAnchor.constraint(equalTo: bottomAnchor),
            body.heightAnchor.constraint(equalToConstant: 96),
        ])
        syncAvatarMetrics()
        registerForTraitChanges([UITraitPreferredContentSizeCategory.self]) { (view: TimelinePlaceholderUIView, _) in
            view.syncAvatarMetrics()
            view.invalidateIntrinsicContentSize()
            view.setNeedsLayout()
        }
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    private func syncAvatarMetrics() {
        let size = avatarSize
        avatarWidthConstraint?.constant = size
        avatarHeightConstraint?.constant = size
        avatar.layer.cornerRadius = size / 2
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        avatarSize + 12 + 96
    }
}

func makeTimelinePlaceholderCardUIView() -> AdaptiveTimelineCardUIView {
    let card = AdaptiveTimelineCardUIView()
    card.setContent(
        UIView.padding(
            TimelinePlaceholderUIView(),
            insets: UIEdgeInsets(
                top: StatusPostLayoutMetrics.topPadding,
                left: TimelineHorizontalInsets.content,
                bottom: StatusPostLayoutMetrics.bottomPaddingWithoutActions,
                right: TimelineHorizontalInsets.content
            )
        )
    )
    return card
}
