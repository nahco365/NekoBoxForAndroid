package io.nekohasekai.sagernet.ui

import android.os.Build
import androidx.annotation.ArrayRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import io.nekohasekai.sagernet.CONNECTION_TEST_URL
import io.nekohasekai.sagernet.DEFAULT_DIRECT_DNS
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.R
import io.nekohasekai.sagernet.database.DataStore

internal enum class SettingKind { Toggle, Choice, Text, Theme, Config }

internal data class GlobalSetting(
    val key: String,
    @StringRes val title: Int,
    val kind: SettingKind,
    val default: String = "",
    @DrawableRes val icon: Int = 0,
    @StringRes val summary: Int = 0,
    @ArrayRes val entries: Int = 0,
    @ArrayRes val values: Int = 0,
)

internal val settingsSections = listOf(
    R.string.general_settings to listOfNotNull(
        GlobalSetting(Key.PERSIST_ACROSS_REBOOT, R.string.auto_connect, SettingKind.Toggle,
            "false", icon = R.drawable.ic_communication_phonelink_ring, summary = R.string.auto_connect_summary),
        GlobalSetting(Key.COMPACT_MODE, R.string.compact_mode, SettingKind.Toggle,
            "false", icon = R.drawable.ic_baseline_view_list_24, summary = R.string.compact_mode_summary),
        GlobalSetting(Key.APP_THEME, R.string.theme, SettingKind.Theme,
            icon = R.drawable.ic_baseline_color_lens_24),
        GlobalSetting(Key.NIGHT_THEME, R.string.night_mode, SettingKind.Choice,
            "0", icon = R.drawable.ic_baseline_wb_sunny_24, entries = R.array.night_mode, values = R.array.int_array_4),
        GlobalSetting(Key.SERVICE_MODE, R.string.service_mode, SettingKind.Choice,
            "vpn", icon = R.drawable.ic_device_developer_mode, entries = R.array.service_modes, values = R.array.service_mode_values),
        GlobalSetting(Key.TUN_IMPLEMENTATION, R.string.tun_implementation, SettingKind.Choice,
            "0", icon = R.drawable.ic_baseline_flip_camera_android_24, entries = R.array.tun_implementation, values = R.array.int_array_3),
        GlobalSetting(Key.MTU, R.string.mtu, SettingKind.Choice,
            "9000", icon = R.drawable.baseline_public_24, entries = R.array.mtu_select, values = R.array.mtu_select),
        GlobalSetting(Key.SPEED_INTERVAL, R.string.speed_interval, SettingKind.Choice,
            "1000", icon = R.drawable.ic_baseline_shutter_speed_24, entries = R.array.notification_entry, values = R.array.notification_value),
        GlobalSetting(Key.PROFILE_TRAFFIC_STATISTICS, R.string.profile_traffic_statistics, SettingKind.Toggle,
            "true", summary = R.string.profile_traffic_statistics_summary),
        GlobalSetting(Key.SHOW_DIRECT_SPEED, R.string.show_direct_speed, SettingKind.Toggle,
            "true", icon = R.drawable.ic_baseline_speed_24, summary = R.string.show_direct_speed_sum),
        GlobalSetting("showGroupInNotification", R.string.show_group_in_notification, SettingKind.Toggle,
            "false"),
        GlobalSetting(Key.ALWAYS_SHOW_ADDRESS, R.string.always_show_address, SettingKind.Toggle,
            "false", icon = R.drawable.ic_baseline_center_focus_weak_24, summary = R.string.always_show_address_sum),
        if (Build.VERSION.SDK_INT < 28) null else
            GlobalSetting(Key.METERED_NETWORK, R.string.metered, SettingKind.Toggle,
            "false", icon = R.drawable.ic_device_data_usage, summary = R.string.metered_summary),
        GlobalSetting(Key.ACQUIRE_WAKE_LOCK, R.string.acquire_wake_lock, SettingKind.Toggle,
            "false", icon = R.drawable.baseline_developer_board_24, summary = R.string.acquire_wake_lock_summary),
        GlobalSetting(Key.LOG_LEVEL, R.string.log_level, SettingKind.Choice,
            "0", icon = R.drawable.ic_baseline_bug_report_24, entries = R.array.log_level, values = R.array.int_array_5),
        GlobalSetting(Key.GLOBAL_CUSTOM_CONFIG, R.string.custom_config, SettingKind.Config,
            icon = R.drawable.ic_baseline_layers_24),
    ),
    R.string.cag_route to listOfNotNull(
        if (DataStore.activeCompactMode) GlobalSetting(Key.PROXY_APPS, R.string.proxied_apps, SettingKind.Toggle,
            "false", icon = R.drawable.ic_navigation_apps, summary = R.string.proxied_apps_summary) else null,
        GlobalSetting(Key.BYPASS_LAN, R.string.route_opt_bypass_lan, SettingKind.Toggle,
            "false", icon = R.drawable.ic_baseline_legend_toggle_24),
        GlobalSetting(Key.BYPASS_LAN_IN_CORE, R.string.bypass_lan_in_core, SettingKind.Toggle,
            "false"),
        GlobalSetting(Key.TRAFFIC_SNIFFING, R.string.traffic_sniffing, SettingKind.Choice,
            "1", icon = R.drawable.ic_baseline_manage_search_24, entries = R.array.traffic_sniffing_values, values = R.array.int_array_2),
        GlobalSetting(Key.RESOLVE_DESTINATION, R.string.resolve_destination, SettingKind.Toggle,
            "false", icon = R.drawable.baseline_wrap_text_24, summary = R.string.resolve_destination_summary),
        GlobalSetting(Key.IPV6_MODE, R.string.ipv6, SettingKind.Choice,
            "0", icon = R.drawable.ic_image_looks_6, entries = R.array.ipv6_mode, values = R.array.int_array_4),
        GlobalSetting(Key.RULES_PROVIDER, R.string.route_rules_provider, SettingKind.Choice,
            "0", icon = R.drawable.ic_baseline_rule_folder_24, entries = R.array.rules_dat_provider,
            values = R.array.rules_dat_provider_values),
    ),
    R.string.cag_dns to listOfNotNull(
        GlobalSetting(Key.REMOTE_DNS, R.string.remote_dns, SettingKind.Text,
            "https://dns.google/dns-query", icon = R.drawable.ic_action_dns),
        GlobalSetting("domain_strategy_for_remote", R.string.domain_strategy_for_remote, SettingKind.Choice,
            "auto", entries = R.array.dns_network_select, values = R.array.dns_network_select),
        GlobalSetting(Key.DIRECT_DNS, R.string.direct_dns, SettingKind.Text,
            DEFAULT_DIRECT_DNS, icon = R.drawable.ic_action_dns),
        GlobalSetting("domain_strategy_for_direct", R.string.domain_strategy_for_direct, SettingKind.Choice,
            "auto", entries = R.array.dns_network_select, values = R.array.dns_network_select),
        GlobalSetting("domain_strategy_for_server", R.string.domain_strategy_for_server, SettingKind.Choice,
            "auto", entries = R.array.dns_network_select, values = R.array.dns_network_select),
        GlobalSetting(Key.ENABLE_DNS_ROUTING, R.string.enable_dns_routing, SettingKind.Toggle,
            "true", icon = R.drawable.ic_baseline_camera_24, summary = R.string.dns_routing_message),
        GlobalSetting(Key.ENABLE_FAKEDNS, R.string.enable_fakedns, SettingKind.Toggle,
            "true", icon = R.drawable.ic_action_lock, summary = R.string.fakedns_message),
    ),
    R.string.inbound_settings to listOfNotNull(
        GlobalSetting(Key.MIXED_PORT, R.string.port_proxy, SettingKind.Text,
            icon = R.drawable.ic_maps_directions_boat),
        GlobalSetting(Key.APPEND_HTTP_PROXY, R.string.append_http_proxy, SettingKind.Toggle,
            "false", summary = R.string.append_http_proxy_sum),
        GlobalSetting(Key.ALLOW_ACCESS, R.string.allow_access, SettingKind.Toggle,
            "false", icon = R.drawable.ic_baseline_nat_24, summary = R.string.allow_access_sum),
    ),
    R.string.cag_misc to listOfNotNull(
        GlobalSetting(Key.CONNECTION_TEST_URL, R.string.connection_test_url, SettingKind.Text,
            CONNECTION_TEST_URL, icon = R.drawable.ic_baseline_cast_connected_24),
        GlobalSetting(Key.ENABLE_CLASH_API, R.string.enable_clash_api, SettingKind.Toggle,
            "false", icon = R.drawable.baseline_construction_24, summary = R.string.enable_clash_api_summary),
        GlobalSetting(Key.NETWORK_CHANGE_RESET_CONNECTIONS, R.string.network_change_reset_connections, SettingKind.Toggle,
            "true", icon = R.drawable.ic_baseline_flip_camera_android_24),
        GlobalSetting(Key.WAKE_RESET_CONNECTIONS, R.string.wake_reset_connections, SettingKind.Toggle,
            "false"),
        GlobalSetting(Key.GLOBAL_ALLOW_INSECURE, R.string.global_allow_insecure, SettingKind.Toggle,
            "false", icon = R.drawable.ic_action_lock_open),
        GlobalSetting(Key.ALLOW_INSECURE_ON_REQUEST, R.string.allow_insecure_on_request_sum, SettingKind.Toggle,
            "false"),
        GlobalSetting(Key.APP_TLS_VERSION, R.string.app_tls_version, SettingKind.Choice,
            "1.2", entries = R.array.app_tls_version, values = R.array.app_tls_version),
        GlobalSetting(Key.SHOW_BOTTOM_BAR, R.string.show_bottom_bar, SettingKind.Toggle,
            "false"),
    ),
)
