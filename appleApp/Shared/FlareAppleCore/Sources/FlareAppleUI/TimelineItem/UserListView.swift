import SwiftUI
import KotlinSharedUI
import FlareAppleCore

struct UserListView: View {
    @Environment(\.openURL) private var openURL
    let data: UiTimelineV2.UserList

    var body: some View {
        VStack(spacing: 8) {
            ScrollView(.horizontal) {
                HStack(spacing: 8) {
                    ForEach(data.users, id: \.key) { user in
                        UserCompatView(data: user)
                            .padding(8)
                            .frame(width: 280)
                            .clipShape(RoundedRectangle(cornerRadius: 16))
                            .overlay(
                                RoundedRectangle(cornerRadius: 16)
                                    .stroke(Color.flareSeparator, lineWidth: 1)
                            )
                            .onTapGesture {
                                user.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                            }
                    }
                }
            }
            if let status = data.post {
                VStack(spacing: 0) {
                    StatusView(data: status, isQuote: true, forceHideActions: true)
                        .environment(\.timelineQuoteAttachmentShape, StatusQuoteLayout.attachmentShape)
                        .padding(StatusQuoteLayout.padding)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .clipShape(StatusQuoteLayout.shape)
                .overlay(
                    StatusQuoteLayout.shape
                        .stroke(Color.flareSeparator, lineWidth: 1)
                )
            }
        }
    }
}
