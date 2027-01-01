package com.hubery.byd.auto.voice

import org.json.JSONArray
import org.json.JSONObject

object VoiceVehicleToolRegistry {
    const val TOOL_CONTROL_WINDOW = "control_window"
    const val TOOL_CONTROL_SUNROOF = "control_sunroof"
    const val TOOL_CONTROL_AC = "control_ac"
    const val TOOL_CONTROL_SEAT = "control_seat"
    const val TOOL_CONTROL_SYSTEM_UI = "control_system_ui"
    const val TOOL_CONTROL_VEHICLE_FEATURE = "control_vehicle_feature"
    const val TOOL_CONTROL_VEHICLE_EXTRA = "control_vehicle_extra"
    const val TOOL_READ_CAR_STATE = "read_car_state"
    const val TOOL_NAVIGATE_PRESET = "navigate_preset"
    const val TOOL_NAVIGATE_TO = "navigate_to"
    const val TOOL_OPEN_APP = "open_app"
    const val TOOL_PLAY_MUSIC = "play_music"
    const val TOOL_CONTROL_MEDIA = "control_media"
    const val TOOL_QUERY_STATUS = "query_vehicle_status"
    const val TOOL_CONTROL_DOOR_LOCK = "control_door_lock"
    const val TOOL_END_SESSION = "end_voice_session"

    fun buildToolsJsonArray(allowDoorLock: Boolean): JSONArray {
        val tools = JSONArray()
        tools.put(controlWindowTool())
        tools.put(controlSunroofTool())
        tools.put(controlAcTool())
        tools.put(controlSeatTool())
        tools.put(controlSystemUiTool())
        tools.put(controlVehicleFeatureTool())
        tools.put(controlVehicleExtraTool())
        tools.put(readCarStateTool())
        tools.put(navigatePresetTool())
        tools.put(navigateToTool())
        tools.put(openAppTool())
        tools.put(playMusicTool())
        tools.put(controlMediaTool())
        tools.put(queryStatusTool())
        if (allowDoorLock) {
            tools.put(controlDoorLockTool())
        }
        tools.put(endSessionTool())
        return tools
    }

    private fun controlWindowTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "target",
                JSONObject()
                    .put("type", "string")
                    .put(
                        "enum",
                        JSONArray(listOf("driver", "passenger", "rear_left", "rear_right", "left_side", "right_side", "all"))
                    )
                    .put(
                        "description",
                        "目标车窗：driver=主驾(左前)，passenger=副驾(右前)，rear_left=左后，rear_right=右后，left_side=左侧两扇，right_side=右侧两扇，all=全部。"
                    )
            )
            .put(
                "action",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("open_full", "open_half", "ventilate", "close", "stop")))
                    .put("description", "动作：open_full=全开/打开，open_half=半开，ventilate=透气/留缝，close=关闭，stop=停止。")
            )

        return functionTool(
            name = TOOL_CONTROL_WINDOW,
            description = "控制比亚迪车窗开合。重要：当用户只说“打开左边车窗”/“关闭左边车窗”/“打开右边车窗”而没有明确是前窗、后窗还是两扇一起时，禁止调用此工具，必须先追问确认（左前主驾、左后，还是左侧两个）。仅在位置明确或用户确认后调用。",
            properties = properties,
            required = listOf("target", "action")
        )
    }

    private fun controlSunroofTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "part",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("moonroof", "sunshade")))
                    .put("description", "部件：moonroof=天窗，sunshade=遮阳帘。")
            )
            .put(
                "action",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("open", "open_half", "ventilate", "close", "stop")))
                    .put("description", "动作：open=打开，open_half=半开，ventilate=透气/起翘，close=关闭，stop=停止。")
            )

        return functionTool(
            name = TOOL_CONTROL_SUNROOF,
            description = "控制天窗或遮阳帘。",
            properties = properties,
            required = listOf("part", "action")
        )
    }

    private fun controlAcTool(): JSONObject {
        val properties = JSONObject()
            .put("power", JSONObject().put("type", "boolean").put("description", "前排空调开关，true=开，false=关。"))
            .put("rear_power", JSONObject().put("type", "boolean").put("description", "后排空调开关，true=开，false=关。"))
            .put("driver_temp", JSONObject().put("type", "integer").put("description", "主驾目标温度，范围 17~33。"))
            .put("passenger_temp", JSONObject().put("type", "integer").put("description", "副驾目标温度，范围 17~33。"))
            .put("driver_temp_delta", JSONObject().put("type", "integer").put("description", "主驾相对调温（如 +1=升高1度，-2=降低2度）。"))
            .put("passenger_temp_delta", JSONObject().put("type", "integer").put("description", "副驾相对调温（如 +1=升高1度，-2=降低2度）。"))
            .put("wind_level", JSONObject().put("type", "integer").put("description", "风量档位，范围 1~7。"))
            .put("wind_level_delta", JSONObject().put("type", "integer").put("description", "相对风量调节（如 +1=风大一点，-1=风小一点）。"))
            .put(
                "cycle_mode",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("inner", "outer")))
                    .put("description", "循环模式：inner=内循环，outer=外循环。")
            )
            .put(
                "wind_mode",
                JSONObject()
                    .put("type", "string")
                    .put(
                        "enum",
                        JSONArray(
                            listOf(
                                "face",
                                "foot",
                                "face_foot",
                                "defrost",
                                "foot_defrost",
                                "face_foot_defrost",
                                "face_defrost"
                            )
                        )
                    )
                    .put("description", "出风模式：face=吹面，foot=吹脚，face_foot=吹面吹脚，defrost=除霜除雾，foot_defrost=吹脚除霜，face_foot_defrost=全面除霜，face_defrost=吹面除霜。")
            )
            .put("auto_mode", JSONObject().put("type", "boolean").put("description", "true=自动空调，false=手动空调。"))
            .put("defrost_front", JSONObject().put("type", "boolean").put("description", "前挡除霜开关。"))
            .put("defrost_rear", JSONObject().put("type", "boolean").put("description", "后挡除霜开关。"))
            .put("ventilation", JSONObject().put("type", "boolean").put("description", "空调通风开关。"))
            .put("compressor", JSONObject().put("type", "boolean").put("description", "A/C 压缩机制冷开关。"))
            .put("max_cooling", JSONObject().put("type", "boolean").put("description", "最大制冷开关。"))
            .put("dual_zone_sync", JSONObject().put("type", "boolean").put("description", "温区同步开关：true=主副驾同步，false=双区独立温控。"))
            .put("rear_wind_level", JSONObject().put("type", "integer").put("description", "后排空调风量档位，范围 1~7。"))
            .put("rear_lock", JSONObject().put("type", "boolean").put("description", "后排空调按键锁开关。"))
            .put("quick_clean", JSONObject().put("type", "boolean").put("description", "快速净化开关。"))
            .put("auto_clean", JSONObject().put("type", "boolean").put("description", "自动净化开关。"))
            .put("anion", JSONObject().put("type", "boolean").put("description", "负离子发生器开关。"))

        return functionTool(
            name = TOOL_CONTROL_AC,
            description = "控制车辆空调与净化（开关、后排空调、主副驾温度及相对调温、风量及相对调风、内外循环、出风模式、自动/手动、前后除霜、通风、A/C压缩机、最大制冷、温区同步、后排风量与后排锁、快速/自动净化、负离子）。至少传一个需要调整的字段。",
            properties = properties,
            required = emptyList()
        )
    }

    private fun controlSeatTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "seat",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("driver", "passenger", "rear_left", "rear_right")))
                    .put("description", "座椅位置：driver=主驾，passenger=副驾，rear_left=左后，rear_right=右后。")
            )
            .put(
                "feature",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("ventilation", "heating", "massage")))
                    .put("description", "功能：ventilation=通风，heating=加热，massage=按摩。")
            )
            .put(
                "level",
                JSONObject()
                    .put("type", "integer")
                    .put("description", "档位：通风/加热为 0=关闭,1=一档,2=二档；按摩为 0=关闭,1~3=强度档位。")
            )
            .put(
                "massage_mode",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("wave", "pulse", "stretch", "waist", "shoulder")))
                    .put("description", "可选按摩模式：wave=波浪，pulse=脉冲，stretch=舒展，waist=腰部，shoulder=肩部。仅 feature=massage 时有效。")
            )

        return functionTool(
            name = TOOL_CONTROL_SEAT,
            description = "控制四门座椅（主驾、副驾、左后、右后）的通风、加热与按摩（含按摩模式）。",
            properties = properties,
            required = listOf("seat", "feature")
        )
    }

    private fun controlSystemUiTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "action",
                JSONObject()
                    .put("type", "string")
                    .put(
                        "enum",
                        JSONArray(
                            listOf(
                                "home",
                                "back",
                                "recents",
                                "split_screen",
                                "lock_screen",
                                "show_nav_bar",
                                "hide_nav_bar",
                                "open_ac_panel",
                                "close_ac_panel",
                                "open_minimal_ac_panel",
                                "close_minimal_ac_panel",
                                "force_landscape_on",
                                "force_landscape_off"
                            )
                        )
                    )
                    .put(
                        "description",
                        "动作：home=回到桌面，back=返回上一页，recents=打开最近任务，split_screen=切换分屏（可配合 first_app/second_app），lock_screen=息屏/锁屏，show_nav_bar=显示自定义导航栏，hide_nav_bar=隐藏自定义导航栏，open_ac_panel=打开空调面板，close_ac_panel=关闭空调面板，open_minimal_ac_panel=打开极简空调浮窗，close_minimal_ac_panel=关闭极简空调浮窗，force_landscape_on=开启强制横屏，force_landscape_off=关闭强制横屏。"
                    )
            )
            .put(
                "first_app",
                JSONObject()
                    .put("type", "string")
                    .put("description", "可选，分屏时的第一个应用名称（如“高德地图”）。仅 action=split_screen 时有效。")
            )
            .put(
                "second_app",
                JSONObject()
                    .put("type", "string")
                    .put("description", "可选，分屏时的第二个应用名称（如“汽水音乐”）。仅 action=split_screen 时有效。")
            )

        return functionTool(
            name = TOOL_CONTROL_SYSTEM_UI,
            description = "执行车机系统与界面操作：回到桌面、返回、最近任务、分屏（支持指定双应用如高德+汽水音乐分屏）、息屏/锁屏、显示或隐藏导航栏、打开或关闭空调面板/极简空调浮窗、开启或关闭强制横屏。禁止用 open_app 去找“分屏”或“桌面”。",
            properties = properties,
            required = listOf("action")
        )
    }

    private fun controlVehicleFeatureTool(): JSONObject {
        val properties = JSONObject()
            .put("engine_sound", JSONObject().put("type", "boolean").put("description", "引擎模拟音（模拟声浪）开关，true=开，false=关。"))
            .put("engine_sound_source", JSONObject().put("type", "integer").put("description", "引擎模拟音音源编号，范围 1~3。"))
            .put("steering_wheel_heating", JSONObject().put("type", "boolean").put("description", "方向盘加热开关，true=开，false=关。"))
            .put("daytime_light", JSONObject().put("type", "boolean").put("description", "日间行车灯开关，true=开，false=关。"))
            .put(
                "energy_feedback",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("standard", "large")))
                    .put("description", "能量回馈强度：standard=标准，large=较大。")
            )

        return functionTool(
            name = TOOL_CONTROL_VEHICLE_FEATURE,
            description = "控制车辆扩展功能：引擎模拟音（模拟声浪）开关与音源、方向盘加热、日间行车灯、能量回馈模式。禁止用 open_app 去找“模拟音”或“模拟声”。至少传一个字段。",
            properties = properties,
            required = emptyList()
        )
    }

    private fun controlVehicleExtraTool(): JSONObject {
        val properties = JSONObject()
            .put("driver_window_position", JSONObject().put("type", "integer").put("description", "主驾车窗开度百分比 0~100（0=全关，100=全开）。"))
            .put("passenger_window_position", JSONObject().put("type", "integer").put("description", "副驾车窗开度百分比 0~100。"))
            .put("rear_left_window_position", JSONObject().put("type", "integer").put("description", "左后车窗开度百分比 0~100。"))
            .put("rear_right_window_position", JSONObject().put("type", "integer").put("description", "右后车窗开度百分比 0~100。"))
            .put("sunshade_percent", JSONObject().put("type", "integer").put("description", "遮阳帘开度百分比 0~100（0=完全关闭，100=完全打开）。"))
            .put(
                "trunk",
                JSONObject().put("type", "string").put("enum", JSONArray(listOf("open", "stop", "close")))
                    .put("description", "后备箱动作：open=打开，stop=停止，close=关闭。仅 P 挡允许操作。")
            )
            .put(
                "screen_rotation",
                JSONObject().put("type", "string").put("enum", JSONArray(listOf("horizontal", "vertical")))
                    .put("description", "中控屏旋转：horizontal=横屏，vertical=竖屏。")
            )
            .put("mirror_auto_fold", JSONObject().put("type", "boolean").put("description", "后视镜锁车自动折叠：true=开，false=关。"))
            .put("mirror_tilt_reverse", JSONObject().put("type", "boolean").put("description", "倒车后视镜自动下翻：true=开，false=关。"))
            .put(
                "ambient_color",
                JSONObject().put("type", "string")
                    .put("enum", JSONArray(listOf("pink", "purple", "dark_blue", "blue", "sky_blue", "cyan", "mint", "light_green", "green", "lime", "yellow", "gold", "amber", "orange", "deep_orange", "red", "crimson", "coral", "warm_white", "cold_white", "ice_blue")))
                    .put("description", "氛围灯颜色。")
            )
            .put("ambient_brightness", JSONObject().put("type", "integer").put("description", "氛围灯亮度 1~6。"))
            .put("ambient_dynamic", JSONObject().put("type", "boolean").put("description", "氛围灯动态效果开关。"))
            .put(
                "fridge_mode",
                JSONObject().put("type", "string").put("enum", JSONArray(listOf("off", "cool", "heat")))
                    .put("description", "冰箱模式：off=关闭，cool=制冷，heat=加热。")
            )
            .put("fridge_cool_temperature", JSONObject().put("type", "integer").put("description", "冰箱制冷温度 -6~6 摄氏度。"))
            .put("fridge_heat_temperature", JSONObject().put("type", "integer").put("description", "冰箱加热温度 35~50 摄氏度。"))
            .put("seat_driver_massage", JSONObject().put("type", "integer").put("description", "主驾按摩档位 0=关闭，1=低，2=中，3=高。"))
            .put("seat_passenger_massage", JSONObject().put("type", "integer").put("description", "副驾按摩档位 0=关闭，1=低，2=中，3=高。"))
            .put("cabin_light", JSONObject().put("type", "boolean").put("description", "车内顶灯开关：true=开，false=关。"))
            .put(
                "dashcam_record",
                JSONObject().put("type", "string").put("enum", JSONArray(listOf("start", "stop")))
                    .put("description", "行车记录仪录像：start=开始，stop=停止。")
            )
            .put("dashcam_photo", JSONObject().put("type", "boolean").put("description", "行车记录仪拍照：传 true 拍照。"))
            .put("dashcam_lock", JSONObject().put("type", "boolean").put("description", "保存/锁定当前行车记录仪紧急视频：传 true 保存。"))
            .put("dashcam_audio", JSONObject().put("type", "boolean").put("description", "行车记录仪录音开关。"))
            .put(
                "dashcam_collision_sensitivity",
                JSONObject().put("type", "string").put("enum", JSONArray(listOf("low", "middle", "high")))
                    .put("description", "行车记录仪碰撞灵敏度：low=低，middle=中，high=高。")
            )
            .put("media_mute", JSONObject().put("type", "boolean").put("description", "媒体静音：true=静音，false=取消静音。"))
            .put("navigation_volume", JSONObject().put("type", "integer").put("description", "导航音量 0~10。"))
            .put(
                "sound_focus",
                JSONObject().put("type", "string").put("enum", JSONArray(listOf("whole_car", "front", "back_seats")))
                    .put("description", "声场聚焦：whole_car=全车，front=前排，back_seats=后排。")
            )
            .put("space_sound", JSONObject().put("type", "boolean").put("description", "空间音效开关。"))
            .put(
                "space_sound_mode",
                JSONObject().put("type", "string").put("enum", JSONArray(listOf("soft", "standard", "strong")))
                    .put("description", "空间音效强度：soft=轻柔，standard=标准，strong=强劲。")
            )
            .put(
                "headrest_sound",
                JSONObject().put("type", "string").put("enum", JSONArray(listOf("off", "surround", "interactive", "exclusive")))
                    .put("description", "头枕音响模式：off=关闭，surround=环绕，interactive=互动，exclusive=独享。")
            )
            .put(
                "sound_style",
                JSONObject().put("type", "string").put("enum", JSONArray(listOf("fidelity", "soft", "dynamic", "heavy", "speech", "custom")))
                    .put("description", "丹拿音效风格：fidelity=原声，soft=轻柔，dynamic=动感，heavy=震撼，speech=人声，custom=自定义。")
            )

        return functionTool(
            name = TOOL_CONTROL_VEHICLE_EXTRA,
            description = "控制车辆扩展功能：车窗百分比开度、遮阳帘百分比、后备箱、中控屏旋转、后视镜自动折叠/倒车下翻、氛围灯颜色/亮度/动态、冰箱模式与温度、主副驾按摩档位、车内顶灯、行车记录仪、媒体静音、导航音量、声场聚焦、空间音效、头枕音响、丹拿音效风格。至少传一个字段；天窗本体出于安全不予控制。",
            properties = properties,
            required = emptyList()
        )
    }

    private fun readCarStateTool(): JSONObject {
        val properties = JSONObject().put(
            "what",
            JSONObject().put("type", "string")
                .put(
                    "enum",
                    JSONArray(
                        listOf(
                            "tyres",
                            "outside_temperature",
                            "inside_temperature",
                            "air_quality",
                            "headrest_sound",
                            "driver_presence",
                            "gear",
                            "location",
                            "media_volume",
                            "all"
                        )
                    )
                )
                .put(
                    "description",
                    "要读取的车机状态：" +
                        "tyres=四轮胎压/温度/胎压报警状态；" +
                        "outside_temperature=车外温度；" +
                        "inside_temperature=车内温度；" +
                        "air_quality=车内/车外 PM2.5 与负离子；" +
                        "headrest_sound=头枕音响模式；" +
                        "driver_presence=主驾座椅是否有人、主驾门是否关闭；" +
                        "gear=当前挡位 P/R/N/D；" +
                        "location=Android 最近记录的车辆位置；" +
                        "media_volume=当前媒体音量与最大值；" +
                        "all=读取以上全部车机状态。"
                )
        )
        return functionTool(
            name = TOOL_READ_CAR_STATE,
            description = "只读读取比亚迪车机状态：胎压、车内外温度、PM2.5 空气质量、头枕音响、主驾在位/车门、挡位、车辆位置、媒体音量。用于回答“胎压多少”“外面多少度”“车内空气怎么样”“现在什么挡位”“音量多大”等只读问题，不修改车辆任何设置。",
            properties = properties,
            required = listOf("what")
        )
    }

    private fun navigatePresetTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "destination",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("home", "company")))
                    .put("description", "预设目的地：home=回家，company=去公司。")
            )

        return functionTool(
            name = TOOL_NAVIGATE_PRESET,
            description = "使用车机高德地图发起回家或去公司导航。",
            properties = properties,
            required = listOf("destination")
        )
    }

    private fun navigateToTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "action",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("navigate", "search_nearby", "exit")))
                    .put("description", "动作：navigate=导航到目的地（默认），search_nearby=搜索附近地点，exit=退出当前导航。")
            )
            .put(
                "destination",
                JSONObject()
                    .put("type", "string")
                    .put("description", "目的地或附近搜索关键词（如“深圳北站”、“充电桩”、“加油站”、“停车场”）。当 action 为 navigate 或 search_nearby 时必填。")
            )

        return functionTool(
            name = TOOL_NAVIGATE_TO,
            description = "使用车机高德地图搜索任意目的地、搜索附近地点（如充电站/加油站/停车场），或退出当前导航。不要把“重新规划路线”等操作语句当作地点名。",
            properties = properties,
            required = listOf("action")
        )
    }

    private fun openAppTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "app_name",
                JSONObject()
                    .put("type", "string")
                    .put("description", "要打开的车机应用名称或别名（如“汽水音乐”、“高德地图”、“微信”、“B站”、“酷我音乐”、“设置”）。")
            )

        return functionTool(
            name = TOOL_OPEN_APP,
            description = "打开车机上已安装的任意应用。",
            properties = properties,
            required = listOf("app_name")
        )
    }

    private fun playMusicTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "mode",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("search", "recommend", "favorite", "recent", "playlist")))
                    .put(
                        "description",
                        "点歌模式：search=搜索并播放指定歌曲/歌手/风格（默认），recommend=每日推荐，favorite=我喜欢的/收藏歌曲，recent=最近播放，playlist=播放我的指定歌单。"
                    )
            )
            .put("song", JSONObject().put("type", "string").put("description", "歌曲名，如“晴天”。"))
            .put("artist", JSONObject().put("type", "string").put("description", "歌手名，如“周杰伦”。"))
            .put("keyword", JSONObject().put("type", "string").put("description", "音乐风格/场景或模糊搜索关键词，如“轻音乐”、“摇滚”。"))
            .put("playlist", JSONObject().put("type", "string").put("description", "歌单名称，仅在 mode=playlist 时必填。"))
            .put("app", JSONObject().put("type", "string").put("description", "目标音乐应用名称，默认“汽水音乐”。"))

        return functionTool(
            name = TOOL_PLAY_MUSIC,
            description = "通过汽水音乐车机版直接搜索并播放指定歌曲、歌手、风格，或播放每日推荐、我喜欢的歌、最近播放、指定歌单。当用户说“打开汽水音乐并播放xxx”时直接调用此工具即可（会自动拉起汽水音乐），无需再单独调用 open_app。",
            properties = properties,
            required = emptyList()
        )
    }

    private fun controlMediaTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "action",
                JSONObject()
                    .put("type", "string")
                    .put(
                        "enum",
                        JSONArray(
                            listOf(
                                "play",
                                "pause",
                                "toggle",
                                "next",
                                "previous",
                                "volume_up",
                                "volume_down",
                                "set_volume",
                                "mute",
                                "unmute",
                                "favorite",
                                "unfavorite",
                                "mode_single",
                                "mode_random",
                                "mode_loop"
                            )
                        )
                    )
                    .put(
                        "description",
                        "媒体控制动作：play=播放/继续播放，pause=暂停，toggle=播放或暂停切换，next=下一首，previous=上一首，volume_up=调大音量，volume_down=调小音量，set_volume=设置音量百分比，mute=静音，unmute=取消静音，favorite=收藏当前歌曲，unfavorite=取消收藏当前歌曲，mode_single=单曲循环，mode_random=随机播放，mode_loop=列表循环。"
                    )
            )
            .put(
                "volume_percent",
                JSONObject()
                    .put("type", "integer")
                    .put("description", "目标媒体音量百分比，范围 0~100。仅在 action=set_volume 时必填。")
            )
            .put(
                "step",
                JSONObject()
                    .put("type", "integer")
                    .put("description", "可选的音量调节步数，范围 1~10；不传则按约 10% 幅度调节。")
            )

        return functionTool(
            name = TOOL_CONTROL_MEDIA,
            description = "控制当前车机媒体播放、音量、收藏与播放模式（播放、暂停、上一首、下一首、调大/调小/设置媒体音量、静音/取消静音、收藏/取消收藏、单曲循环/随机播放/列表循环）。",
            properties = properties,
            required = listOf("action")
        )
    }

    private fun queryStatusTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "scope",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("all", "ac", "bodywork", "battery", "tyre", "pm25", "energy", "features")))
                    .put("description", "查询范围：all=综合，ac=空调，bodywork=车门后备箱引擎盖，battery=电量，tyre=四轮胎压，pm25=车内外PM2.5与负离子，energy=整车运行模式（HEV/EV）与总里程/EV里程/HEV里程，features=模拟音/方向盘加热/日行灯/能量回馈。")
            )

        return functionTool(
            name = TOOL_QUERY_STATUS,
            description = "查询当前车辆空调、车门车身、电量、胎压、PM2.5、整车运行模式（HEV/EV）、总里程/EV里程/HEV里程或模拟音等扩展功能状态。",
            properties = properties,
            required = emptyList()
        )
    }

    private fun controlDoorLockTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "action",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("lock", "unlock")))
                    .put("description", "门锁动作：lock=全车锁门，unlock=全车解锁。")
            )

        return functionTool(
            name = TOOL_CONTROL_DOOR_LOCK,
            description = "控制全车门锁锁定或解锁（高安全操作）。",
            properties = properties,
            required = listOf("action")
        )
    }

    private fun endSessionTool(): JSONObject {
        val properties = JSONObject()
            .put(
                "reason",
                JSONObject()
                    .put("type", "string")
                    .put("description", "用户表达结束对话的原因。")
            )

        return functionTool(
            name = TOOL_END_SESSION,
            description = "仅在用户明确表示退出、再见、拜拜、不聊了、关闭语音助手时调用，以在回复后自动结束通话。",
            properties = properties,
            required = listOf("reason")
        )
    }

    private fun functionTool(
        name: String,
        description: String,
        properties: JSONObject,
        required: List<String>
    ): JSONObject {
        val params = JSONObject()
            .put("type", "object")
            .put("properties", properties)
        if (required.isNotEmpty()) {
            params.put("required", JSONArray(required))
        }
        return JSONObject()
            .put("type", "function")
            .put("name", name)
            .put("description", description)
            .put("parameters", params)
    }
}
