// Điều hướng gốc. Có phiên: màn hình theo SessionView.phase (ARMING → chờ GPS, RUNNING/PAUSED → chạy, ENDED → kết
// quả). Không có phiên (IDLE): onboarding lần đầu, rồi Home / Lịch sử / Cài đặt / bản ghi lịch sử.
import SwiftUI
import ZombieCore

enum Screen: Equatable {
    case home
    case history
    case settings
    case record(String)
}

struct RootView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var scenePhase
    @State private var screen: Screen = .home

    var body: some View {
        ZStack {
            model.colors.bg.ignoresSafeArea()
            content
            if let n = model.countdown {
                CountdownOverlay(n: n)
            }
            PermissionOverlays()
            if let msg = model.toast, model.phase != SessionPhase.running && model.phase != SessionPhase.paused {
                VStack {
                    ToastText(text: msg)
                    Spacer()
                }
                .padding(.top, 8)
                .allowsHitTesting(false)
            }
        }
        // Phông mặc định của app (Be Vietnam Pro) cho mọi chữ không đặt phông riêng.
        .font(ZFont.ui(16))
        // Chữ lớn (prefs.largeText): tối thiểu xLarge, vẫn theo cỡ chữ hệ thống nếu lớn hơn.
        .dynamicTypeSize(model.prefs.largeText ? DynamicTypeSize.xLarge ... DynamicTypeSize.accessibility5
                                                 : DynamicTypeSize.xSmall ... DynamicTypeSize.accessibility5)
        .onChange(of: scenePhase) { _, p in
            // .inactive (kéo Trung tâm điều khiển, sắp khoá máy) giữ nguyên; chỉ .background mới dừng cập nhật UI.
            if p == .active {
                model.setForeground(true)
                RunNotifications.clear()
            } else if p == .background {
                model.setForeground(false)
            }
        }
        .onAppear {
            if model.demoName == "history" {
                screen = .history
            }
        }
    }

    @ViewBuilder
    private var content: some View {
        let ph = model.phase
        if ph == SessionPhase.arming {
            ArmingView().padding(.top, 1)
        } else if ph == SessionPhase.running || ph == SessionPhase.paused {
            RunScreen()
        } else if ph == SessionPhase.ended {
            if let rec = model.view?.result {
                ResultsView(record: rec, fresh: true, onDone: {
                    screen = .home
                    model.controller.resetToIdle()
                    model.refresh()
                })
                .padding(.top, 1)
            } else {
                Color.clear.onAppear {
                    model.controller.resetToIdle()
                    model.refresh()
                }
            }
        } else if !model.prefs.onboarded {
            OnboardingView().padding(.top, 1)
        } else {
            // Lề trên 1 pt: nội dung cuộn không còn vẽ lấn lên vùng thanh trạng thái / Dynamic Island.
            idleContent.padding(.top, 1)
        }
    }

    @ViewBuilder
    private var idleContent: some View {
        switch screen {
        case .home:
            HomeView(onHistory: { screen = .history }, onSettings: { screen = .settings })
        case .history:
            HistoryView(onClose: { screen = .home }, onOpen: { id in screen = .record(id) })
        case .settings:
            SettingsView(onClose: { screen = .home })
        case .record(let id):
            if let rec = model.runs.first(where: { $0.id == id }) {
                ResultsView(record: rec, fresh: false, onDone: { screen = .history })
            } else {
                HistoryView(onClose: { screen = .home }, onOpen: { rid in screen = .record(rid) })
            }
        }
    }
}

/// Câu báo ngắn dạng viên thuốc (toast).
struct ToastText: View {
    @Environment(AppModel.self) private var model
    let text: String

    var body: some View {
        Text(text)
            .font(ZFont.ui(15, .medium))
            .foregroundStyle(model.colors.text)
            .lineLimit(3)
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(ThemeColors.panel, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .accessibilityAddTraits(.updatesFrequently)
    }
}
