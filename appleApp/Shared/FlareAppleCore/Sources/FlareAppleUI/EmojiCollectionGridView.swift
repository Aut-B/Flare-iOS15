#if os(iOS)
import FlareAppleCore
import Kingfisher
@preconcurrency import KotlinSharedUI
import SwiftUI
import UIKit

struct EmojiScrollRequest: Equatable {
    let id = UUID()
    let sectionID: EmojiPickerSectionID
}

struct EmojiCollectionGridView: UIViewControllerRepresentable {
    let snapshot: EmojiPickerSnapshot
    let snapshotVersion: Int
    let topContentInset: CGFloat
    let bottomContentInset: CGFloat
    let scrollRequest: EmojiScrollRequest?
    let onSelect: (UiEmoji) -> Void
    let onActiveSectionChange: (EmojiPickerSectionID) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(
            onSelect: onSelect,
            onActiveSectionChange: onActiveSectionChange
        )
    }

    func makeUIViewController(context: Context) -> EmojiCollectionViewController {
        let coordinator = context.coordinator
        coordinator.snapshot = snapshot
        coordinator.snapshotVersion = snapshotVersion

        let layout = makeLayout(coordinator: coordinator)
        let controller = EmojiCollectionViewController(collectionViewLayout: layout)
        let collectionView = controller.collectionView
        collectionView.dataSource = coordinator
        collectionView.delegate = coordinator
        collectionView.prefetchDataSource = coordinator
        coordinator.collectionView = collectionView

        controller.updateContentInsets(top: topContentInset, bottom: bottomContentInset)
        return controller
    }

    func updateUIViewController(_ controller: EmojiCollectionViewController, context: Context) {
        let coordinator = context.coordinator
        coordinator.onSelect = onSelect
        coordinator.onActiveSectionChange = onActiveSectionChange

        controller.updateContentInsets(top: topContentInset, bottom: bottomContentInset)

        let collectionView = controller.collectionView
        if coordinator.snapshotVersion != snapshotVersion {
            let modeChanged = coordinator.snapshot.isSearching != snapshot.isSearching
            coordinator.snapshot = snapshot
            coordinator.snapshotVersion = snapshotVersion
            EmojiImageLoader.shared.cancelAllPrefetches()
            collectionView.reloadData()
            if snapshot.isSearching || modeChanged {
                let topOffset = CGPoint(x: 0, y: -collectionView.adjustedContentInset.top)
                collectionView.setContentOffset(topOffset, animated: false)
            }
        }

        if let scrollRequest, coordinator.lastHandledScrollRequestID != scrollRequest.id {
            coordinator.lastHandledScrollRequestID = scrollRequest.id
            coordinator.scrollToSection(scrollRequest.sectionID)
        }
    }

    static func dismantleUIViewController(_ uiViewController: EmojiCollectionViewController, coordinator: Coordinator) {
        EmojiImageLoader.shared.cancelAllPrefetches()
    }

    private func makeLayout(coordinator: Coordinator) -> UICollectionViewCompositionalLayout {
        UICollectionViewCompositionalLayout { [weak coordinator] sectionIndex, environment in
            let containerWidth = environment.container.effectiveContentSize.width
            let horizontalInset: CGFloat = 12
            let spacing: CGFloat = 4
            let availableWidth = max(1, containerWidth - horizontalInset * 2)
            let columnCount = max(4, Int(floor((availableWidth + spacing) / 56)))

            let itemSize = NSCollectionLayoutSize(
                widthDimension: .fractionalWidth(1.0 / CGFloat(columnCount)),
                heightDimension: .absolute(46)
            )
            let item = NSCollectionLayoutItem(layoutSize: itemSize)

            let groupSize = NSCollectionLayoutSize(
                widthDimension: .fractionalWidth(1.0),
                heightDimension: .absolute(46)
            )
            let group = NSCollectionLayoutGroup.horizontal(
                layoutSize: groupSize,
                repeatingSubitem: item,
                count: columnCount
            )
            group.interItemSpacing = .fixed(spacing)

            let section = NSCollectionLayoutSection(group: group)
            section.interGroupSpacing = spacing
            section.contentInsets = NSDirectionalEdgeInsets(
                top: 4,
                leading: horizontalInset,
                bottom: 10,
                trailing: horizontalInset
            )

            if let snapshot = coordinator?.snapshot,
               !snapshot.isSearching,
               sectionIndex < snapshot.sections.count,
               snapshot.sections[sectionIndex].showsHeader {
                let headerSize = NSCollectionLayoutSize(
                    widthDimension: .fractionalWidth(1.0),
                    heightDimension: .estimated(30)
                )
                let header = NSCollectionLayoutBoundarySupplementaryItem(
                    layoutSize: headerSize,
                    elementKind: UICollectionView.elementKindSectionHeader,
                    alignment: .top
                )
                header.pinToVisibleBounds = false
                section.boundarySupplementaryItems = [header]
            }

            return section
        }
    }

    @MainActor
    final class Coordinator: NSObject, UICollectionViewDataSource, UICollectionViewDelegate, UICollectionViewDataSourcePrefetching {
        var snapshot: EmojiPickerSnapshot = EmojiPickerCatalog.build(
            categories: [:],
            recent: [],
            query: "",
            historyLoaded: false,
            uncategorizedTitle: "",
            recentTitle: ""
        )
        var snapshotVersion: Int = -1
        var lastHandledScrollRequestID: UUID?
        var onSelect: (UiEmoji) -> Void
        var onActiveSectionChange: (EmojiPickerSectionID) -> Void
        weak var collectionView: UICollectionView?

        private var activeSectionID: EmojiPickerSectionID?
        private var scrollSpyUnlockDate: Date = .distantPast

        init(
            onSelect: @escaping (UiEmoji) -> Void,
            onActiveSectionChange: @escaping (EmojiPickerSectionID) -> Void
        ) {
            self.onSelect = onSelect
            self.onActiveSectionChange = onActiveSectionChange
        }

        private func currentDisplayScale() -> CGFloat {
            max(collectionView?.traitCollection.displayScale ?? 3.0, 1.0)
        }

        private func emojiEntry(at indexPath: IndexPath) -> (emoji: UiEmoji, categoryTitle: String)? {
            if snapshot.isSearching {
                guard indexPath.section == 0, indexPath.item < snapshot.searchResults.count else {
                    return nil
                }
                let match = snapshot.searchResults[indexPath.item]
                return (match.emoji, match.categoryTitle)
            }
            guard indexPath.section < snapshot.sections.count else { return nil }
            let section = snapshot.sections[indexPath.section]
            guard indexPath.item < section.items.count else { return nil }
            return (section.items[indexPath.item], section.displayTitle)
        }

        func scrollToSection(_ targetID: EmojiPickerSectionID) {
            guard !snapshot.isSearching,
                  let collectionView,
                  let sectionIndex = snapshot.sections.firstIndex(where: { $0.id == targetID }) else {
                return
            }

            activeSectionID = targetID
            scrollSpyUnlockDate = Date().addingTimeInterval(0.35)
            collectionView.layoutIfNeeded()

            let indexPath = IndexPath(item: 0, section: sectionIndex)
            let headerY: CGFloat? = if snapshot.sections[sectionIndex].showsHeader {
                collectionView.layoutAttributesForSupplementaryElement(
                    ofKind: UICollectionView.elementKindSectionHeader,
                    at: indexPath
                )?.frame.minY
            } else {
                nil
            }
            let itemY = collectionView.layoutAttributesForItem(at: indexPath)?.frame.minY
            guard let rawTargetY = headerY ?? itemY else {
                if !snapshot.sections[sectionIndex].items.isEmpty {
                    collectionView.scrollToItem(at: indexPath, at: .top, animated: true)
                }
                return
            }

            let minOffset = -collectionView.adjustedContentInset.top
            let maxOffset = max(
                minOffset,
                collectionView.contentSize.height - collectionView.bounds.height + collectionView.adjustedContentInset.bottom
            )
            let clampedY = min(max(rawTargetY - collectionView.adjustedContentInset.top, minOffset), maxOffset)
            collectionView.setContentOffset(CGPoint(x: 0, y: clampedY), animated: true)
        }

        // MARK: - UICollectionViewDataSource

        func numberOfSections(in collectionView: UICollectionView) -> Int {
            if snapshot.isSearching {
                return snapshot.searchResults.isEmpty ? 0 : 1
            }
            return snapshot.sections.count
        }

        func collectionView(_ collectionView: UICollectionView, numberOfItemsInSection section: Int) -> Int {
            if snapshot.isSearching {
                return snapshot.searchResults.count
            }
            guard section < snapshot.sections.count else { return 0 }
            return snapshot.sections[section].items.count
        }

        func collectionView(_ collectionView: UICollectionView, cellForItemAt indexPath: IndexPath) -> UICollectionViewCell {
            let cell = collectionView.dequeueReusableCell(
                withReuseIdentifier: EmojiCollectionCell.reuseIdentifier,
                for: indexPath
            ) as! EmojiCollectionCell

            if let entry = emojiEntry(at: indexPath) {
                let scale = currentDisplayScale()
                let maxPixelSize = EmojiImageLoader.canonicalPixelSize(for: scale)
                cell.configure(
                    emoji: entry.emoji,
                    maxPixelSize: maxPixelSize,
                    displayScale: scale
                )
            }
            return cell
        }

        func collectionView(
            _ collectionView: UICollectionView,
            viewForSupplementaryElementOfKind kind: String,
            at indexPath: IndexPath
        ) -> UICollectionReusableView {
            let header = collectionView.dequeueReusableSupplementaryView(
                ofKind: kind,
                withReuseIdentifier: EmojiCollectionSectionHeaderView.reuseIdentifier,
                for: indexPath
            ) as! EmojiCollectionSectionHeaderView

            if !snapshot.isSearching, indexPath.section < snapshot.sections.count {
                let section = snapshot.sections[indexPath.section]
                header.configure(title: section.displayTitle, count: section.items.count)
            }
            return header
        }

        // MARK: - UICollectionViewDelegate

        func collectionView(_ collectionView: UICollectionView, didSelectItemAt indexPath: IndexPath) {
            guard let entry = emojiEntry(at: indexPath) else { return }
            onSelect(entry.emoji)
        }

        func collectionView(
            _ collectionView: UICollectionView,
            contextMenuConfigurationForItemAt indexPath: IndexPath,
            point: CGPoint
        ) -> UIContextMenuConfiguration? {
            guard let entry = emojiEntry(at: indexPath) else { return nil }
            let selectTitle = FlareAppleUILocalization.string("emoji_insert_action", fallback: "Select")
            let emoji = entry.emoji
            let categoryTitle = entry.categoryTitle

            return UIContextMenuConfiguration(
                identifier: nil,
                previewProvider: {
                    let previewController = UIHostingController(
                        rootView: EmojiPreviewCard(item: emoji, categoryTitle: categoryTitle)
                    )
                    previewController.view.backgroundColor = .clear
                    let targetSize = previewController.sizeThatFits(in: CGSize(width: 240, height: 220))
                    previewController.preferredContentSize = CGSize(
                        width: max(targetSize.width, 150),
                        height: max(targetSize.height, 130)
                    )
                    return previewController
                },
                actionProvider: { [weak self] _ in
                    let selectAction = UIAction(
                        title: selectTitle,
                        image: UIImage(systemName: "plus.circle")
                    ) { _ in
                        self?.onSelect(emoji)
                    }
                    return UIMenu(children: [selectAction])
                }
            )
        }

        func scrollViewDidScroll(_ scrollView: UIScrollView) {
            guard !snapshot.isSearching,
                  !snapshot.sections.isEmpty,
                  Date() >= scrollSpyUnlockDate,
                  let collectionView else {
                return
            }

            let visibleTopY = scrollView.contentOffset.y + scrollView.adjustedContentInset.top + 12
            var bestSection: Int?
            var bestTopY = CGFloat.greatestFiniteMagnitude

            for indexPath in collectionView.indexPathsForVisibleItems {
                guard let attrs = collectionView.layoutAttributesForItem(at: indexPath) else { continue }
                guard attrs.frame.maxY >= visibleTopY else { continue }
                if attrs.frame.minY < bestTopY || (attrs.frame.minY == bestTopY && indexPath.section < (bestSection ?? Int.max)) {
                    bestTopY = attrs.frame.minY
                    bestSection = indexPath.section
                }
            }

            guard let resolvedIndex = bestSection,
                  resolvedIndex < snapshot.sections.count else {
                return
            }
            let resolvedID = snapshot.sections[resolvedIndex].id
            if resolvedID != activeSectionID {
                activeSectionID = resolvedID
                onActiveSectionChange(resolvedID)
            }
        }

        // MARK: - UICollectionViewDataSourcePrefetching

        func collectionView(_ collectionView: UICollectionView, prefetchItemsAt indexPaths: [IndexPath]) {
            let scale = currentDisplayScale()
            let maxPixelSize = EmojiImageLoader.canonicalPixelSize(for: scale)
            let medias = indexPaths.compactMap { emojiEntry(at: $0)?.emoji.media }
            EmojiImageLoader.shared.prefetch(medias, maxPixelSize: maxPixelSize, displayScale: scale)
        }

        func collectionView(_ collectionView: UICollectionView, cancelPrefetchingForItemsAt indexPaths: [IndexPath]) {
            let keys = indexPaths.compactMap { emojiEntry(at: $0)?.emoji.media.cacheKey }
            EmojiImageLoader.shared.cancelPrefetch(cacheKeys: keys)
        }
    }
}

@MainActor
final class EmojiCollectionViewController: UIViewController {
    let collectionView: UICollectionView

    private var desiredTopInset: CGFloat = 0
    private var desiredBottomInset: CGFloat = 0
    private var hasAppliedInitialOffset = false
    private weak var registeredHostController: UIViewController?

    init(collectionViewLayout: UICollectionViewLayout) {
        self.collectionView = UICollectionView(frame: .zero, collectionViewLayout: collectionViewLayout)
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .clear

        collectionView.frame = view.bounds
        collectionView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        collectionView.backgroundColor = .clear
        collectionView.alwaysBounceVertical = true
        collectionView.keyboardDismissMode = .onDrag
        collectionView.contentInsetAdjustmentBehavior = .automatic

        if #available(iOS 26.0, *) {
            collectionView.topEdgeEffect.style = .soft
            collectionView.bottomEdgeEffect.style = .soft
        }

        collectionView.register(
            EmojiCollectionCell.self,
            forCellWithReuseIdentifier: EmojiCollectionCell.reuseIdentifier
        )
        collectionView.register(
            EmojiCollectionSectionHeaderView.self,
            forSupplementaryViewOfKind: UICollectionView.elementKindSectionHeader,
            withReuseIdentifier: EmojiCollectionSectionHeaderView.reuseIdentifier
        )

        view.addSubview(collectionView)
        setContentScrollView(collectionView, for: .all)
    }

    override func didMove(toParent parent: UIViewController?) {
        super.didMove(toParent: parent)
        registerWithEnclosingSheetIfNeeded()
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        registerWithEnclosingSheetIfNeeded()
    }

    override func willMove(toParent parent: UIViewController?) {
        super.willMove(toParent: parent)
        if parent == nil, let host = registeredHostController {
            host.setContentScrollView(nil, for: .all)
            registeredHostController = nil
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        applyInsetsIfNeeded()
        if !hasAppliedInitialOffset, collectionView.bounds.height > 0 {
            hasAppliedInitialOffset = true
            let topY = -collectionView.adjustedContentInset.top
            collectionView.setContentOffset(CGPoint(x: 0, y: topY), animated: false)
        }
    }

    func updateContentInsets(top: CGFloat, bottom: CGFloat) {
        let changed = abs(desiredTopInset - top) > 0.5 || abs(desiredBottomInset - bottom) > 0.5
        desiredTopInset = top
        desiredBottomInset = bottom
        if changed && isViewLoaded {
            applyInsetsIfNeeded()
        }
    }

    private func applyInsetsIfNeeded() {
        let previousAdjustedTop = collectionView.adjustedContentInset.top
        let wasAtTop = collectionView.contentOffset.y <= -previousAdjustedTop + 1

        if abs(collectionView.contentInset.top - desiredTopInset) > 0.5 {
            collectionView.contentInset.top = desiredTopInset
            collectionView.verticalScrollIndicatorInsets.top = desiredTopInset
        }
        if abs(collectionView.contentInset.bottom - desiredBottomInset) > 0.5 {
            collectionView.contentInset.bottom = desiredBottomInset
            collectionView.verticalScrollIndicatorInsets.bottom = desiredBottomInset
        }

        let newAdjustedTop = collectionView.adjustedContentInset.top
        if wasAtTop, abs(newAdjustedTop - previousAdjustedTop) > 0.5 {
            collectionView.setContentOffset(CGPoint(x: 0, y: -newAdjustedTop), animated: false)
        }
    }

    private func registerWithEnclosingSheetIfNeeded() {
        setContentScrollView(collectionView, for: .all)

        // Wire the collection view into the enclosing SwiftUI hosting controller so
        // UISheetPresentationController tracks scroll-to-expand and pull-to-collapse 1:1.
        if let host = parent {
            host.setContentScrollView(collectionView, for: .all)
            registeredHostController = host
        }
        if let sheet = sheetPresentationController
            ?? parent?.sheetPresentationController
            ?? navigationController?.sheetPresentationController {
            sheet.prefersScrollingExpandsWhenScrolledToEdge = true
        }
    }
}

private final class EmojiCollectionCell: UICollectionViewCell {
    static let reuseIdentifier = "EmojiCollectionCell"

    private let highlightView = UIView()
    private let placeholderView = UIView()
    private let imageView = UIImageView()

    private var currentCacheKey: String?
    private var loadTask: Task<Void, Never>?

    override init(frame: CGRect) {
        super.init(frame: frame)

        highlightView.layer.cornerRadius = 10
        highlightView.layer.cornerCurve = .continuous
        highlightView.backgroundColor = UIColor.secondaryLabel.withAlphaComponent(0.16)
        highlightView.alpha = 0
        contentView.addSubview(highlightView)

        placeholderView.layer.cornerRadius = 6
        placeholderView.layer.cornerCurve = .continuous
        placeholderView.backgroundColor = UIColor.secondaryLabel.withAlphaComponent(0.08)
        contentView.addSubview(placeholderView)

        imageView.contentMode = .scaleAspectFit
        imageView.clipsToBounds = true
        contentView.addSubview(imageView)

        isAccessibilityElement = true
        accessibilityTraits = .button
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    override var isHighlighted: Bool {
        didSet {
            UIView.animate(withDuration: 0.12, delay: 0, options: [.beginFromCurrentState, .allowUserInteraction]) {
                self.highlightView.alpha = self.isHighlighted ? 1 : 0
                self.contentView.transform = self.isHighlighted
                    ? CGAffineTransform(scaleX: 0.86, y: 0.86)
                    : .identity
            }
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        highlightView.frame = contentView.bounds
        let iconSize: CGFloat = 32
        imageView.frame = CGRect(
            x: (contentView.bounds.width - iconSize) / 2,
            y: (contentView.bounds.height - iconSize) / 2,
            width: iconSize,
            height: iconSize
        )
        let placeholderSize: CGFloat = 24
        placeholderView.frame = CGRect(
            x: (contentView.bounds.width - placeholderSize) / 2,
            y: (contentView.bounds.height - placeholderSize) / 2,
            width: placeholderSize,
            height: placeholderSize
        )
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        loadTask?.cancel()
        loadTask = nil
        currentCacheKey = nil
        imageView.image = nil
        placeholderView.isHidden = false
        highlightView.alpha = 0
        contentView.transform = .identity
    }

    func configure(emoji: UiEmoji, maxPixelSize: Int, displayScale: CGFloat) {
        accessibilityLabel = emoji.shortcode
        let media = emoji.media
        let cacheKey = media.cacheKey

        if currentCacheKey == cacheKey, imageView.image != nil {
            placeholderView.isHidden = true
            return
        }

        loadTask?.cancel()
        loadTask = nil
        currentCacheKey = cacheKey

        if let cached = EmojiImageLoader.shared.cachedThumbnail(for: media, maxPixelSize: maxPixelSize) {
            imageView.image = cached
            placeholderView.isHidden = true
            return
        }

        imageView.image = nil
        placeholderView.isHidden = false
        loadTask = Task { @MainActor [weak self] in
            let image = await EmojiImageLoader.shared.loadThumbnail(
                for: media,
                maxPixelSize: maxPixelSize,
                displayScale: displayScale
            )
            guard !Task.isCancelled,
                  let self,
                  self.currentCacheKey == cacheKey else {
                return
            }
            if let image {
                self.imageView.image = image
                self.placeholderView.isHidden = true
            }
        }
    }
}

final class EmojiCollectionSectionHeaderView: UICollectionReusableView {
    static let reuseIdentifier = "EmojiCollectionSectionHeaderView"

    private let titleLabel = UILabel()
    private let countLabel = UILabel()

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear

        titleLabel.font = .preferredFont(forTextStyle: .footnote).withWeight(.semibold)
        titleLabel.adjustsFontForContentSizeCategory = true
        titleLabel.textColor = .secondaryLabel
        titleLabel.lineBreakMode = .byTruncatingTail
        titleLabel.translatesAutoresizingMaskIntoConstraints = false

        countLabel.font = .monospacedDigitSystemFont(ofSize: UIFont.preferredFont(forTextStyle: .caption2).pointSize, weight: .regular)
        countLabel.textColor = .tertiaryLabel
        countLabel.setContentHuggingPriority(.required, for: .horizontal)
        countLabel.setContentCompressionResistancePriority(.required, for: .horizontal)
        countLabel.translatesAutoresizingMaskIntoConstraints = false

        addSubview(titleLabel)
        addSubview(countLabel)

        NSLayoutConstraint.activate([
            titleLabel.leadingAnchor.constraint(equalTo: leadingAnchor, constant: 16),
            titleLabel.topAnchor.constraint(equalTo: topAnchor, constant: 10),
            titleLabel.bottomAnchor.constraint(equalTo: bottomAnchor, constant: -4),

            countLabel.leadingAnchor.constraint(greaterThanOrEqualTo: titleLabel.trailingAnchor, constant: 8),
            countLabel.trailingAnchor.constraint(equalTo: trailingAnchor, constant: -16),
            countLabel.centerYAnchor.constraint(equalTo: titleLabel.centerYAnchor),
        ])
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    func configure(title: String, count: Int) {
        titleLabel.text = title
        countLabel.text = "\(count)"
    }
}

private extension UIFont {
    func withWeight(_ weight: UIFont.Weight) -> UIFont {
        let descriptor = fontDescriptor.addingAttributes([
            .traits: [UIFontDescriptor.TraitKey.weight: weight],
        ])
        return UIFont(descriptor: descriptor, size: pointSize)
    }
}
#endif
