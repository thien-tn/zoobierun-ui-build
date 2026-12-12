package com.thientn.zombierun.core

/** Cấu hình đường như bản web (TS): đuổi thẳng khi offline, bước cuối finalHopMaxM, không lọc way. Cho test đối chiếu TS. */
val LEGACY_ROAD = RoadConfig(strictRoads = false, walkableFilter = false)

/** Động cơ chạy luật cũ của bản web (đáp án vàng và các ca port từ bộ test TS). App native dùng luật chặt. */
fun LegacyZombieEngine(graphProvider: () -> RoadGraph = { RoadGraph() }): ZombieEngine =
    ZombieEngine(road = LEGACY_ROAD, graphProvider = graphProvider)
