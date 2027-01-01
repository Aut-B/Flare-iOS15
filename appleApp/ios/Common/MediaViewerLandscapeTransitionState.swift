enum MediaViewerOrientationAction: Equatable {
    case none
    case setLandscape(Bool)
}

/// Serializes landscape geometry updates with the post summary sheet so UIKit's
/// modal-transition orientation lock cannot bounce a concurrent rotation back to portrait.
struct MediaViewerLandscapeTransitionState {
    private enum Phase {
        case idle
        case dismissingPostSheet(enterLandscapeOnDismiss: Bool)
        case waitingForPortraitRotation(generation: Int)
    }

    private var isPostSheetActive = false
    private var phase: Phase = .idle
    private var nextPortraitGeneration = 0

    var blocksPostSheetPresentation: Bool {
        switch phase {
        case .idle:
            return false
        case .dismissingPostSheet, .waitingForPortraitRotation:
            return true
        }
    }

    var isDismissingPostSheet: Bool {
        if case .dismissingPostSheet = phase {
            return true
        }
        return false
    }

    var portraitWaitGeneration: Int? {
        if case .waitingForPortraitRotation(let generation) = phase {
            return generation
        }
        return nil
    }

    mutating func postSheetWillPresent() {
        isPostSheetActive = true
    }

    mutating func postSheetDidAppear(isPresented: Bool) {
        guard isPresented else { return }
        isPostSheetActive = true
    }

    mutating func beginPostSheetDismissal() {
        guard isPostSheetActive else { return }
        if case .dismissingPostSheet = phase { return }
        phase = .dismissingPostSheet(enterLandscapeOnDismiss: false)
    }

    mutating func beginViewerDismissal() {
        if case .dismissingPostSheet = phase {
            phase = .dismissingPostSheet(enterLandscapeOnDismiss: false)
        }
    }

    @discardableResult
    mutating func requestLandscape(_ enabled: Bool, isCurrentlyLandscape: Bool) -> MediaViewerOrientationAction {
        if enabled {
            if isPostSheetActive || isDismissingPostSheet {
                phase = .dismissingPostSheet(enterLandscapeOnDismiss: true)
                return .none
            }
            phase = .idle
            return .setLandscape(true)
        }

        if isDismissingPostSheet {
            phase = .dismissingPostSheet(enterLandscapeOnDismiss: false)
            return .none
        }

        if isCurrentlyLandscape {
            nextPortraitGeneration += 1
            phase = .waitingForPortraitRotation(generation: nextPortraitGeneration)
        } else {
            phase = .idle
        }
        return .setLandscape(false)
    }

    @discardableResult
    mutating func postSheetDidDismiss() -> MediaViewerOrientationAction {
        isPostSheetActive = false
        guard case .dismissingPostSheet(let enterLandscape) = phase else {
            return .none
        }
        phase = .idle
        return enterLandscape ? .setLandscape(true) : .none
    }

    mutating func portraitRotationDidSettle(generation: Int) {
        guard case .waitingForPortraitRotation(let activeGeneration) = phase,
              activeGeneration == generation else {
            return
        }
        phase = .idle
    }

    @discardableResult
    mutating func disappear(isLandscapeViewing: Bool) -> MediaViewerOrientationAction {
        let deferredLandscape: Bool
        if case .dismissingPostSheet(let enterLandscape) = phase {
            deferredLandscape = enterLandscape
        } else {
            deferredLandscape = false
        }
        isPostSheetActive = false
        phase = .idle
        return (isLandscapeViewing && !deferredLandscape) ? .setLandscape(false) : .none
    }
}
