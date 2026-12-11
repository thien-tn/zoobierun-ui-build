// Bản đồ MapLibre (UIViewRepresentable). Tiết kiệm pin: 30 fps, không dùng chấm vị trí của MapLibre (không bật
// CLLocationManager thứ hai) — người chạy là GeoJSON + circle/symbol layer; mỗi nguồn chỉ cập nhật khi dữ liệu đổi
// (SessionView mới, mẫu GPS mới, lộ trình có điểm mới); lộ trình vẽ tăng dần (phần "đóng băng" + phần đuôi).
// Camera theo người chạy: một lần setCenter có hoạt ảnh cho mỗi mẫu GPS. Mock GPS: chạm bản đồ = chạy tới đó.
import MapLibre
import SwiftUI
import UIKit
import ZombieCore

struct RunMapView: UIViewRepresentable {
    let view: SessionView
    let styleURL: String
    let lang: String
    let accentARGB: Int64
    let failed: Bool
    let onFailed: () -> Void
    let onTap: (Double, Double) -> Void

    func makeCoordinator() -> RunMapCoordinator {
        return RunMapCoordinator()
    }

    func makeUIView(context: Context) -> MLNMapView {
        let c = context.coordinator
        c.onFailed = onFailed
        c.onTap = onTap
        c.accentARGB = accentARGB
        c.lang = lang
        let url = failed ? MapStyleFallback.url() : URL(string: styleURL)
        c.styleURL = styleURL
        c.usingFallback = failed
        let map = MLNMapView(frame: .zero, styleURL: url)
        map.delegate = c
        map.preferredFramesPerSecond = MLNMapViewPreferredFramesPerSecond.lowPower
        map.showsUserLocation = false
        map.isRotateEnabled = false
        map.isPitchEnabled = false
        map.compassView.isHidden = true
        map.logoView.isHidden = false
        map.setZoomLevel(RunMapCoordinator.followZoom, animated: false)
        let tap = UITapGestureRecognizer(target: c, action: #selector(RunMapCoordinator.handleTap(_:)))
        for r in map.gestureRecognizers ?? [] {
            if let t = r as? UITapGestureRecognizer, t.numberOfTapsRequired == 2 {
                tap.require(toFail: t)
            }
        }
        map.addGestureRecognizer(tap)
        c.map = map
        c.pendingView = view
        return map
    }

    func updateUIView(_ map: MLNMapView, context: Context) {
        let c = context.coordinator
        c.onFailed = onFailed
        c.onTap = onTap
        // Đổi nguồn bản đồ / lỗi tải → tải style mới (nguồn + layer của app thêm lại khi style xong).
        if failed && !c.usingFallback {
            c.usingFallback = true
            c.resetStyleState()
            map.styleURL = MapStyleFallback.url()
        } else if !failed && styleURL != c.styleURL {
            c.styleURL = styleURL
            c.usingFallback = false
            c.resetStyleState()
            map.styleURL = URL(string: styleURL)
        }
        if lang != c.lang {
            c.lang = lang
            if let st = c.style { c.localizeLabels(st) }
        }
        c.update(view)
    }

    static func dismantleUIView(_ map: MLNMapView, coordinator: RunMapCoordinator) {
        coordinator.stopPop()
        map.delegate = nil
    }
}

final class RunMapCoordinator: NSObject, MLNMapViewDelegate {
    static let followZoom: Double = 16

    weak var map: MLNMapView?
    var style: MLNStyle?
    var onFailed: (() -> Void)?
    var onTap: ((Double, Double) -> Void)?
    var accentARGB: Int64 = 0xFFBC_FF36
    var lang = "vi"
    var styleURL = ""
    var usingFallback = false
    /// SessionView chưa vẽ được vì style chưa tải xong.
    var pendingView: SessionView?

    private var meSource: MLNShapeSource?
    private var zombieSource: MLNShapeSource?
    private var pendingSource: MLNShapeSource?
    private var trackSource: MLNShapeSource?
    private var tailSource: MLNShapeSource?
    private var pendingImages = Set<String>()

    // Trạng thái "đã vẽ" để chỉ cập nhật khi đổi.
    private var lastView: SessionView?
    private var lastFixT: Int64 = -1
    private var centered = false
    private var lastPendingKey = ""
    private var trackAnchor: TrackPoint?
    private var trackCount = -1
    private var trackLastT: Int64 = -2
    private var trackShown = false

    // "Bật ra" khi zombie xuất hiện: icon-size 0,2 → 1 trong 0,4 s.
    private var popStart: [String: CFTimeInterval] = [:]
    private var popTimer: Timer?
    private let popDuration: CFTimeInterval = 0.4

    func resetStyleState() {
        style = nil
        meSource = nil
        zombieSource = nil
        pendingSource = nil
        trackSource = nil
        tailSource = nil
        pendingImages.removeAll()
        lastView = nil
        lastFixT = -1
        lastPendingKey = ""
        trackAnchor = nil
        trackCount = -1
        trackLastT = -2
        trackShown = false
    }

    // MARK: - MLNMapViewDelegate

    func mapView(_ mapView: MLNMapView, didFinishLoading style: MLNStyle) {
        self.style = style
        addAppLayers(style)
        localizeLabels(style)
        if let v = pendingView {
            update(v)
        }
    }

    func mapViewDidFailLoadingMap(_ mapView: MLNMapView, withError error: Error) {
        // Chỉ khi style chưa sẵn sàng (lỗi tile lẻ sau đó không tính).
        if style == nil && !usingFallback {
            onFailed?()
        }
    }

    @objc func handleTap(_ g: UITapGestureRecognizer) {
        guard let map = map, g.state == .ended else { return }
        let p = g.location(in: map)
        let coord = map.convert(p, toCoordinateFrom: map)
        onTap?(coord.latitude, coord.longitude)
    }

    // MARK: - Style

    private func addAppLayers(_ st: MLNStyle) {
        // Lộ trình: phần "đóng băng" + phần đuôi, cùng kiểu nét.
        let track = MLNShapeSource(identifier: "zr-track", shape: nil, options: nil)
        let tail = MLNShapeSource(identifier: "zr-track-tail", shape: nil, options: nil)
        st.addSource(track)
        st.addSource(tail)
        for (lid, src) in [("zr-track-line", track), ("zr-track-tail-line", tail)] {
            let l = MLNLineStyleLayer(identifier: lid, source: src)
            l.lineColor = NSExpression(forConstantValue: MapMarkers.uiColor(rgb: 0x4FC3FF))
            l.lineWidth = NSExpression(forConstantValue: 3)
            l.lineOpacity = NSExpression(forConstantValue: 0.6)
            st.addLayer(l)
        }
        // Điểm sắp xuất hiện.
        let pending = MLNShapeSource(identifier: "zr-pending", shape: nil, options: nil)
        st.addSource(pending)
        let pl = MLNSymbolStyleLayer(identifier: "zr-pending-icon", source: pending)
        pl.iconImageName = NSExpression(forKeyPath: "img")
        pl.iconAllowsOverlap = NSExpression(forConstantValue: true)
        pl.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        st.addLayer(pl)
        // Zombie: ảnh theo loại / trạng thái; zombie gần nhất có vòng trắng bên dưới.
        for (name, img) in MapMarkers.zombieImages() {
            st.setImage(img, forName: name)
        }
        let zombies = MLNShapeSource(identifier: "zr-zombies", shape: nil, options: nil)
        st.addSource(zombies)
        let ring = MLNCircleStyleLayer(identifier: "zr-zombies-nearest", source: zombies)
        ring.circleRadius = NSExpression(forKeyPath: "hr")
        ring.circleOpacity = NSExpression(forConstantValue: 0)
        ring.circleStrokeColor = NSExpression(forConstantValue: UIColor.white)
        ring.circleStrokeWidth = NSExpression(forConstantValue: 2.5)
        ring.circleStrokeOpacity = NSExpression(forConstantValue: 0.9)
        ring.predicate = NSPredicate(format: "hr != nil")
        st.addLayer(ring)
        let zl = MLNSymbolStyleLayer(identifier: "zr-zombies-icon", source: zombies)
        zl.iconImageName = NSExpression(forKeyPath: "img")
        zl.iconScale = NSExpression(forKeyPath: "s")
        zl.iconOpacity = NSExpression(forKeyPath: "op")
        zl.symbolSortKey = NSExpression(forKeyPath: "k")
        zl.iconAllowsOverlap = NSExpression(forConstantValue: true)
        zl.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        st.addLayer(zl)
        // Người chạy: quầng mờ + mũi tên hướng (khi biết) + chấm accent viền trắng, trên cùng.
        let me = MLNShapeSource(identifier: "zr-me", shape: nil, options: nil)
        st.addSource(me)
        st.setImage(MapMarkers.arrow(accentARGB: accentARGB), forName: MapMarkers.imgArrow)
        let accent = MapMarkers.uiColor(argb: accentARGB)
        let halo = MLNCircleStyleLayer(identifier: "zr-me-halo", source: me)
        halo.circleColor = NSExpression(forConstantValue: accent)
        halo.circleRadius = NSExpression(forConstantValue: 18)
        halo.circleOpacity = NSExpression(forConstantValue: 0.22)
        st.addLayer(halo)
        let arrow = MLNSymbolStyleLayer(identifier: "zr-me-arrow", source: me)
        arrow.iconImageName = NSExpression(forConstantValue: MapMarkers.imgArrow)
        arrow.iconRotation = NSExpression(forKeyPath: "h")
        arrow.iconRotationAlignment = NSExpression(forConstantValue: "map")
        arrow.iconAllowsOverlap = NSExpression(forConstantValue: true)
        arrow.iconIgnoresPlacement = NSExpression(forConstantValue: true)
        arrow.predicate = NSPredicate(format: "h != nil")
        st.addLayer(arrow)
        let dot = MLNCircleStyleLayer(identifier: "zr-me-dot", source: me)
        dot.circleColor = NSExpression(forConstantValue: accent)
        dot.circleRadius = NSExpression(forConstantValue: 8)
        dot.circleStrokeColor = NSExpression(forConstantValue: UIColor.white)
        dot.circleStrokeWidth = NSExpression(forConstantValue: 3)
        st.addLayer(dot)
        trackSource = track
        tailSource = tail
        pendingSource = pending
        zombieSource = zombies
        meSource = me
    }

    /// Nhãn địa danh theo ngôn ngữ app: coalesce(name:<lang>, name) cho mọi symbol layer có dùng "name" (trừ "zr-").
    func localizeLabels(_ st: MLNStyle) {
        let expr: NSExpression
        if lang == "en" {
            expr = NSExpression(format: "mgl_coalesce({%K, %K, %K})", "name:en", "name_en", "name")
        } else {
            expr = NSExpression(format: "mgl_coalesce({%K, %K})", "name:" + lang, "name")
        }
        for layer in st.layers {
            guard let sl = layer as? MLNSymbolStyleLayer, !sl.identifier.hasPrefix("zr-") else { continue }
            guard let tf = sl.text else { continue }
            if !tf.description.contains("name") { continue }
            sl.text = expr
        }
    }

    // MARK: - Cập nhật dữ liệu

    func update(_ v: SessionView) {
        pendingView = v
        guard style != nil else { return }
        if v === lastView { return }
        lastView = v
        updateMe(v)
        updateZombies(v)
        updatePending(v)
        updateTrack(v)
    }

    private func setShape(_ src: MLNShapeSource?, _ json: String) {
        guard let src = src, let data = json.data(using: .utf8) else { return }
        do {
            src.shape = try MLNShape(data: data, encoding: String.Encoding.utf8.rawValue)
        } catch {
            NSLog("RunMap: GeoJSON lỗi: %@", String(describing: error))
        }
    }

    private func updateMe(_ v: SessionView) {
        guard let f = v.fix, f.timestamp != lastFixT, let map = map else { return }
        lastFixT = f.timestamp
        setShape(meSource, MapGeoJSON.me(lat: f.lat, lng: f.lng, heading: f.headingDeg?.doubleValue))
        let target = CLLocationCoordinate2D(latitude: f.lat, longitude: f.lng)
        if !centered {
            map.setCenter(target, zoomLevel: RunMapCoordinator.followZoom, animated: false)
            centered = true
        } else {
            map.setCenter(target, animated: true)
        }
    }

    private func updateZombies(_ v: SessionView) {
        let now = CACurrentMediaTime()
        let reduce = UIAccessibility.isReduceMotionEnabled
        var ids = Set<String>()
        for z in v.zombies {
            ids.insert(z.id)
            if popStart[z.id] == nil {
                // Chỉ "bật ra" zombie vừa xuất hiện (mở lại màn hình sau một lúc thì không bật cả đàn).
                popStart[z.id] = (!reduce && v.elapsedS - z.spawnedAt < 2.0) ? now : 0
            }
        }
        for k in Array(popStart.keys) where !ids.contains(k) {
            popStart.removeValue(forKey: k)
        }
        renderZombies(v, now: now)
    }

    private func renderZombies(_ v: SessionView, now: CFTimeInterval) {
        var popping = false
        let frozen = v.rewards.freezeLeftS > 0
        let json = MapGeoJSON.zombies(v, frozen: frozen) { id in
            let st = self.popStart[id] ?? 0
            if st > 0 && now - st < self.popDuration {
                popping = true
                return 0.2 + 0.8 * MapStyleFallback.easeOutBack((now - st) / self.popDuration)
            }
            return 1.0
        }
        setShape(zombieSource, json)
        if popping {
            startPop()
        } else {
            stopPop()
        }
    }

    private func startPop() {
        if popTimer != nil { return }
        let t = Timer(timeInterval: 0.066, repeats: true) { [weak self] _ in
            guard let self = self, let v = self.lastView else { return }
            self.renderZombies(v, now: CACurrentMediaTime())
        }
        RunLoop.main.add(t, forMode: .common)
        popTimer = t
    }

    func stopPop() {
        popTimer?.invalidate()
        popTimer = nil
    }

    private func updatePending(_ v: SessionView) {
        // Không có điểm nào: khoá không đổi theo giây → không dựng lại nguồn rỗng mỗi giây.
        let key = v.pending.isEmpty ? "-" : "\(v.pending.count):\(Int(v.elapsedS))"
        if key == lastPendingKey { return }
        lastPendingKey = key
        setShape(pendingSource, MapGeoJSON.pending(v) { secs in self.pendingImage(secs) })
    }

    private func pendingImage(_ secs: Int) -> String {
        let n = max(0, min(99, secs))
        let name = "zr-p-\(n)"
        if !pendingImages.contains(name), let st = style {
            st.setImage(MapMarkers.pending(n), forName: name)
            pendingImages.insert(name)
        }
        return name
    }

    /// Lộ trình tăng dần: nguồn "đóng băng" tới điểm neo (dựng lại khi đuôi > 256 điểm), nguồn đuôi từ neo tới cuối.
    private func updateTrack(_ v: SessionView) {
        let t = v.track
        let n = t.count
        let lastT: Int64 = n > 0 ? t[n - 1].t : -1
        // core trả cùng lộ trình khi không có điểm mới (ở trần maxTrackPoints size đứng yên nên so cả điểm cuối).
        if n == trackCount && lastT == trackLastT { return }
        trackCount = n
        trackLastT = lastT
        if n < 2 {
            if trackShown {
                setShape(trackSource, MapGeoJSON.empty)
                setShape(tailSource, MapGeoJSON.empty)
            }
            trackAnchor = nil
            trackShown = false
            return
        }
        var k = -1
        if let a = trackAnchor {
            var i = n - 1
            let lo = max(0, n - 1 - 256)
            while i >= lo {
                let p = t[i]
                if p.t == a.t && p.lat == a.lat && p.lng == a.lng {
                    k = i
                    break
                }
                i -= 1
            }
        }
        if k < 0 {
            setShape(trackSource, MapGeoJSON.track(t, from: 0, to: n))
            if trackShown { setShape(tailSource, MapGeoJSON.empty) }
            trackAnchor = t[n - 1]
        } else {
            setShape(tailSource, MapGeoJSON.track(t, from: k, to: n))
        }
        trackShown = true
    }
}
