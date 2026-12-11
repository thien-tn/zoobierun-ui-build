// Extension WidgetKit chỉ chứa Live Activity của phiên chạy: thẻ trên màn hình khoá và Dynamic Island.
// Không có nút bấm (v1): chạm vào thẻ là mở app. Đồng hồ đếm ngược do hệ thống vẽ (Text(timerInterval:)), nên giữa
// hai lần app cập nhật (đổi mức đe doạ / pha, hoặc tối đa vài lần mỗi phút) không tốn CPU của app.
import ActivityKit
import SwiftUI
import WidgetKit

@main
struct ZombieRunWidgets: WidgetBundle {
    var body: some Widget {
        RunActivityWidget()
    }
}

struct RunActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: RunActivityAttributes.self) { context in
            RunLockScreenView(appName: context.attributes.appName, state: context.state)
                .activityBackgroundTint(Color.black.opacity(0.8))
                .activitySystemActionForegroundColor(Color.white)
        } dynamicIsland: { context in
            let state = context.state
            return DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(state.distanceText)
                            .font(.title3.weight(.bold))
                            .monospacedDigit()
                            .foregroundStyle(Color.white)
                        Text(context.attributes.appName)
                            .font(.caption2)
                            .foregroundStyle(Color.gray)
                    }
                }
                DynamicIslandExpandedRegion(.trailing) {
                    RunTimeText(state: state)
                        .font(.title3.weight(.bold))
                        .foregroundStyle(Color.white)
                        .frame(maxWidth: 90, alignment: .trailing)
                }
                DynamicIslandExpandedRegion(.bottom) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(state.headline)
                            .font(.headline)
                            .foregroundStyle(RunActivityStyle.color(state.threat))
                            .lineLimit(1)
                            .minimumScaleFactor(0.7)
                        if !state.detail.isEmpty {
                            Text(state.detail)
                                .font(.subheadline)
                                .foregroundStyle(Color.white)
                                .lineLimit(1)
                                .minimumScaleFactor(0.7)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            } compactLeading: {
                Image(systemName: RunActivityStyle.symbol(state))
                    .foregroundStyle(RunActivityStyle.color(state.threat))
            } compactTrailing: {
                RunTimeText(state: state)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Color.white)
                    .frame(maxWidth: 48)
            } minimal: {
                Image(systemName: RunActivityStyle.symbol(state))
                    .foregroundStyle(RunActivityStyle.color(state.threat))
            }
            .keylineTint(RunActivityStyle.color(state.threat))
        }
    }
}

/// Thẻ trên màn hình khoá / biểu ngữ: trái là trạng thái + zombie gần nhất, phải là thời gian còn lại + quãng đường.
struct RunLockScreenView: View {
    let appName: String
    let state: RunActivityAttributes.ContentState

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            Image(systemName: RunActivityStyle.symbol(state))
                .font(.title2.weight(.bold))
                .foregroundStyle(RunActivityStyle.color(state.threat))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(state.headline)
                    .font(.headline)
                    .foregroundStyle(RunActivityStyle.color(state.threat))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                Text(state.detail.isEmpty ? appName : state.detail)
                    .font(.subheadline)
                    .foregroundStyle(Color.white.opacity(0.85))
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            Spacer(minLength: 8)
            VStack(alignment: .trailing, spacing: 2) {
                RunTimeText(state: state)
                    .font(.title2.weight(.bold))
                    .foregroundStyle(Color.white)
                    .frame(maxWidth: 110, alignment: .trailing)
                Text(state.distanceText)
                    .font(.subheadline)
                    .monospacedDigit()
                    .foregroundStyle(Color.white.opacity(0.85))
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
    }
}

/// Thời gian còn lại: đang chạy thì hệ thống tự đếm ngược tới endsAt; còn lại hiện chuỗi đứng yên.
struct RunTimeText: View {
    let state: RunActivityAttributes.ContentState

    var body: some View {
        let now = Date()
        if state.phase == "running", let end = state.endsAt, end > now {
            Text(timerInterval: now...end, countsDown: true)
                .monospacedDigit()
                .multilineTextAlignment(.trailing)
        } else {
            Text(state.timeText)
                .monospacedDigit()
        }
    }
}

enum RunActivityStyle {
    /// Màu theo mức đe doạ, cố định như màu cảnh báo của app (không đổi theo bảng màu).
    static func color(_ threat: Int) -> Color {
        switch threat {
        case 3: return Color(red: 1.0, green: 0.36, blue: 0.36)
        case 1, 2: return Color(red: 1.0, green: 0.76, blue: 0.28)
        default: return Color(red: 0.74, green: 1.0, blue: 0.21)
        }
    }

    static func symbol(_ state: RunActivityAttributes.ContentState) -> String {
        switch state.phase {
        case "paused": return "pause.fill"
        case "arming": return "location.fill"
        case "ended": return "flag.checkered"
        default: return state.threat >= 2 ? "exclamationmark.triangle.fill" : "figure.run"
        }
    }
}
