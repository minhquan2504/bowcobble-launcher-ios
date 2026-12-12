#pragma once

// BowCobble Launcher iOS: preconfigured settings for the BowCobble VN server (play.bowcobble.io.vn).
// GPL-3.0 derivative of CocoLauncher-iOS / Angel Aura Amethyst / PojavLauncher.

// Profile created on first start (Minecraft 1.21.1 + Fabric Loader 0.20.1).
#define COCO_PROFILE_NAME           @"BowCobble VN"
#define COCO_VERSION_ID             @"fabric-loader-0.20.1-1.21.1"
#define COCO_GAME_DIR_NAME          @"BowCobbleLite"
#define COCO_PROFILE_GAME_DIR       @"./BowCobbleLite"
#define COCO_PROFILE_ICON_URL       @"https://bowcobble.io.vn/images/cobblevn-logo.png"

// BowCobble Mobile Lite pack (99 Modrinth mods + BowCobble overrides + 5D/6D resource pack + mobile options/servers).
// Every file is verified by SHA-1; only HTTPS URLs on bowcobble.io.vn/api/launcher/files/ and cdn.modrinth.com/ are accepted.
#define COCO_PACK_MANIFEST_URL      @"https://bowcobble.io.vn/api/ios/manifest"
#define COCO_PACK_URL_PREFIX        @"https://bowcobble.io.vn/api/launcher/files/"
#define COCO_PACK_MODRINTH_PREFIX   @"https://cdn.modrinth.com/"
#define COCO_PACK_R2_PREFIX         @""
#define COCO_PACK_MARKER            @".bowcobble-pack.json"

// Help page & SideStore distribution endpoints hosted on bowcobble.io.vn.
#define COCO_HELP_URL               @"https://bowcobble.io.vn/download#ios"
#define COCO_IOS_SOURCE_URL         @"https://bowcobble.io.vn/ios/source.json"
#define COCO_IOS_DOWNLOAD_PAGE      @"https://bowcobble.io.vn/download#ios"
// Latest IPA, file named after CFBundleIdentifier (SideStore install?url= requires exact match).
#define COCO_IOS_IPA_URL            @"https://bowcobble.io.vn/ios/vn.bowcobble.launcher.ios.ipa"

// BowCobble VN home screen & live server status.
#define COCO_MINECRAFT_VERSION      @"1.21.1"
#define COCO_SERVER_HOST            @"play.bowcobble.io.vn"
#define COCO_SERVER_PORT            25565
#define COCO_DISCORD_URL            @"https://discord.gg/7fMQn84J6D"
// Event text over the home art; falls back to bundled resources/cocoui/hero_events.json when offline.
#define COCO_EVENT_URL              @"https://bowcobble.io.vn/ios/events.json"
#define COCO_EVENTS_URL             @"https://bowcobble.io.vn/ios/events.json"
