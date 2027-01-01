import Combine
import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
import UIKit

/// UIKit AI TLDR summary renderer for status detail cells.
///
/// This intentionally avoids UIHostingController so summarized content has a
/// deterministic UIKit measurement path.
final class StatusTranslateUIView: UIView, TimelineHeightProviding {
    var content: UiRichText? { didSet { configureIfNeeded() } }
    var contentWarning: UiRichText? { didSet { configureIfNeeded() } }
    var isSummaryAvailable = false {
        didSet {
            guard isSummaryAvailable != oldValue else { return }
            if !isSummaryAvailable {
                isSummaryExpanded = false
                resetPresenter()
            }
            updateButtonVisibility()
            setNeedsHeightUpdate()
        }
    }
    var preferredContentSizeCategory: UIContentSizeCategory = FlareDynamicType.defaultContentSizeCategory {
        didSet {
            let font = UIFont.preferredFont(
                forTextStyle: .body,
                compatibleWith: UITraitCollection(preferredContentSizeCategory: preferredContentSizeCategory)
            )
            tldrButton.titleLabel?.font = font
            summaryResult.preferredContentSizeCategory = preferredContentSizeCategory
        }
    }
    var onLocalHeightInvalidated: (() -> Void)?

    private let buttonRow = UIView()
    private let tldrButton = UIButton(type: .system)
    private let summaryResult = TextResultView()

    private var summaryPresenter: KotlinPresenter<UiState<NSString>>?
    private var cancellables = Set<AnyCancellable>()

    private var isSummaryExpanded = false
    private var lastContentSignature: String?
    private var lastContentWarningSignature: String?

    private static let verticalSpacing: CGFloat = 4

    override init(frame: CGRect) {
        super.init(frame: frame)
        commonInit()
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        commonInit()
    }

    @MainActor
    deinit {
        cancellables.removeAll()
        summaryPresenter = nil
    }

    private func commonInit() {
        clipsToBounds = false
        tldrButton.setTitle(String(localized: "status_tldr"), for: .normal)
        tldrButton.contentHorizontalAlignment = .leading
        tldrButton.addTarget(self, action: #selector(toggleSummary), for: .touchUpInside)

        addSubview(buttonRow)
        buttonRow.addSubview(tldrButton)
        addSubview(summaryResult)

        summaryResult.isHidden = true
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        performLayout(width: bounds.width, assignFrames: true)
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        let width = targetSize.width.isFinite && targetSize.width > 0
            ? targetSize.width
            : bounds.width
        guard width > 0, width.isFinite else {
            return super.systemLayoutSizeFitting(
                targetSize,
                withHorizontalFittingPriority: horizontalFittingPriority,
                verticalFittingPriority: verticalFittingPriority
            )
        }
        return CGSize(width: width, height: timelineHeight(for: width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard showsSummaryButton, width > 0, width.isFinite else { return nil }
        return ceil(performLayout(width: width, assignFrames: false))
    }

    func prepareForPoolRemoval() {
        onLocalHeightInvalidated = nil
        content = nil
        contentWarning = nil
        lastContentSignature = nil
        lastContentWarningSignature = nil
        isSummaryExpanded = false
        resetPresenter()
        summaryResult.reset()
        updateButtonVisibility()
        removeFromSuperview()
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    private var showsSummaryButton: Bool {
        content?.isEmpty == false && content?.isLongText == true && isSummaryAvailable
    }

    private func configureIfNeeded() {
        guard let content else {
            resetPresenter()
            lastContentSignature = nil
            lastContentWarningSignature = nil
            isSummaryExpanded = false
            updateButtonVisibility()
            setNeedsHeightUpdate()
            return
        }

        let contentSignature = content.toTranslatableText()
        let contentWarningSignature = contentWarning?.toTranslatableText()
        guard contentSignature != lastContentSignature ||
              contentWarningSignature != lastContentWarningSignature else {
            updateButtonVisibility()
            return
        }

        lastContentSignature = contentSignature
        lastContentWarningSignature = contentWarningSignature
        resetPresenter()
        summaryResult.reset()
        isSummaryExpanded = false
        updateButtonVisibility()
        setNeedsHeightUpdate()
    }

    private func updateButtonVisibility() {
        let visible = showsSummaryButton
        buttonRow.isHidden = !visible
        tldrButton.isHidden = !visible
        summaryResult.isHidden = !isSummaryExpanded || !visible
    }

    @objc private func toggleSummary() {
        guard showsSummaryButton else { return }
        isSummaryExpanded.toggle()
        updateButtonVisibility()
        if isSummaryExpanded {
            ensureSummaryPresenter()
        }
        setNeedsHeightUpdate()
        invalidateContainingCollectionLayout()
    }

    private func ensureSummaryPresenter() {
        guard let content, summaryPresenter == nil else { return }
        let source: String
        if let contentWarning, !contentWarning.isEmpty {
            source = "Content Warning:\n\(contentWarning.toTranslatableText())\n\nContent:\n\(content.toTranslatableText())"
        } else {
            source = "Content:\n\(content.toTranslatableText())"
        }
        let targetLanguage = currentTargetLanguage()
        let presenter = KotlinPresenter(
            presenter: AiTLDRPresenter(source: source, targetLanguage: targetLanguage)
        )
        summaryPresenter = presenter
        presenter.statePublisher
            .receive(on: DispatchQueue.main)
            .sink { [weak self] state in
                self?.summaryResult.render(state: state)
                self?.setNeedsHeightUpdate()
                self?.invalidateContainingCollectionLayout()
            }
            .store(in: &cancellables)
    }

    private func resetPresenter() {
        cancellables.removeAll()
        summaryPresenter = nil
    }

    private func currentTargetLanguage() -> String {
        flareCurrentLanguageCode
    }

    private func setNeedsHeightUpdate() {
        invalidateIntrinsicContentSize()
        setNeedsLayout()
        superview?.setNeedsLayout()
        onLocalHeightInvalidated?()
    }

    private func invalidateContainingCollectionLayout() {
        var responder: UIResponder? = self
        var cellRef: UICollectionViewCell?
        while let current = responder {
            if cellRef == nil, let cell = current as? UICollectionViewCell {
                cellRef = cell
            }
            if let collectionView = current as? UICollectionView {
                if let cell = cellRef, let indexPath = collectionView.indexPath(for: cell) {
                    let context = UICollectionViewLayoutInvalidationContext()
                    context.invalidateItems(at: [indexPath])
                    collectionView.collectionViewLayout.invalidateLayout(with: context)
                } else {
                    collectionView.collectionViewLayout.invalidateLayout()
                }
                // iOS 15 回退：移除冗余的 performBatchUpdates(nil)。动画 completion 里
                // 再进 performBatchUpdates 会触发 UICollectionView 重入断言崩溃；
                // invalidateLayout 已让布局重新查询单元高度。
                return
            }
            responder = current.next
        }
    }

    @discardableResult
    private func performLayout(width: CGFloat, assignFrames: Bool) -> CGFloat {
        guard width > 0, width.isFinite, showsSummaryButton else { return 0 }
        var y: CGFloat = 0

        let fittingSize = CGSize(width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude)
        let rowHeight = ceil(max(tldrButton.sizeThatFits(fittingSize).height, 1))
        if assignFrames {
            buttonRow.frame = CGRect(x: 0, y: y, width: width, height: rowHeight)
            let tldrWidth = min(tldrButton.sizeThatFits(CGSize(width: .greatestFiniteMagnitude, height: rowHeight)).width, width)
            tldrButton.frame = CGRect(x: 0, y: 0, width: tldrWidth, height: rowHeight)
        }
        y += rowHeight

        if !summaryResult.isHidden {
            y += Self.verticalSpacing
            let height = childHeight(of: summaryResult, for: width)
            if assignFrames {
                summaryResult.frame = CGRect(x: 0, y: y, width: width, height: height)
            }
            y += height
        }

        return y
    }
}

private final class TextResultView: UIView, TimelineHeightProviding {
    var preferredContentSizeCategory: UIContentSizeCategory = FlareDynamicType.defaultContentSizeCategory {
        didSet { label.setPostText(label.text, preferredContentSizeCategory: preferredContentSizeCategory) }
    }
    private let label = UILabel()
    private let spinner = UIActivityIndicatorView(style: .medium)
    private var isLoading = false

    override init(frame: CGRect) {
        super.init(frame: frame)
        label.numberOfLines = 0
        label.font = .preferredFont(forTextStyle: .body)
        label.textColor = .flarePostLabel
        addSubview(label)
        addSubview(spinner)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    func reset() {
        showLoading()
    }

    func showLoading() {
        isLoading = true
        label.text = nil
        spinner.startAnimating()
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    func showText(_ text: String) {
        isLoading = false
        spinner.stopAnimating()
        label.setPostText(text, preferredContentSizeCategory: preferredContentSizeCategory)
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    func render(state: UiState<NSString>) {
        switch onEnum(of: state) {
        case .success(let success):
            showText(String(success.data))
        case .error(let error):
            showText(error.throwable.message ?? "Unknown Error")
        case .loading:
            showLoading()
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        if isLoading {
            spinner.frame = CGRect(x: 0, y: 0, width: 28, height: 28)
            label.frame = .zero
        } else {
            spinner.frame = .zero
            label.frame = bounds
        }
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        if isLoading {
            return 28
        }
        let size = label.sizeThatFits(CGSize(width: width, height: CGFloat.greatestFiniteMagnitude))
        return ceil(size.height)
    }
}
