import SwiftUI
import KotlinSharedUI
import FlareAppleCore

struct StatusTldrView: View {
    let content: UiRichText
    let contentWarning: UiRichText?
    @State private var enableTLDR: Bool = false

    var body: some View {
        VStack(
            alignment: .leading,
            spacing: 0
        ) {
            Button {
                enableTLDR.toggle()
            } label: {
                Text("status_tldr", bundle: FlareAppleUILocalization.bundle)
            }
            .buttonStyle(.borderless)

            if enableTLDR {
                TLDRView(content: content, contentWarning: contentWarning)
                    .padding(.top, 4)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct TLDRView: View {
    @StateObject private var presenter: KotlinPresenter<UiState<NSString>>
    
    init(
        content: UiRichText,
        contentWarning: UiRichText?
    ) {
        let text = if let cw = contentWarning, !cw.isEmpty {
            "Content Warning:\n\(cw.toTranslatableText())\n\nContent:\n\(content.toTranslatableText())"
        } else {
            "Content:\n\(content.toTranslatableText())"
        }
        self._presenter = .init(wrappedValue: .init(presenter: AiTLDRPresenter(source: text, targetLanguage: flareCurrentLanguageCode)))
    }
    
    var body: some View {
        StateView(state: presenter.state) { text in
            Text(String(text))
                .lineLimit(nil)
                .fixedSize(horizontal: false, vertical: true)
        } errorContent: { error in
            Text(error.message ?? "Unknown Error")
                .lineLimit(nil)
                .fixedSize(horizontal: false, vertical: true)
        } loadingContent: {
            ProgressView()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

public struct TLDRTextView: View {
    @StateObject private var presenter: KotlinPresenter<UiState<NSString>>
    
    public init(
        text: String
    ) {
        self._presenter = .init(wrappedValue: .init(presenter: AiTLDRPresenter(source: text, targetLanguage: flareCurrentLanguageCode)))
    }
    
    public var body: some View {
        StateView(state: presenter.state) { text in
            Text(String(text))
                .lineLimit(nil)
                .fixedSize(horizontal: false, vertical: true)
        } errorContent: { error in
            Text(error.message ?? "Unknown Error")
                .lineLimit(nil)
                .fixedSize(horizontal: false, vertical: true)
        } loadingContent: {
            ProgressView()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
