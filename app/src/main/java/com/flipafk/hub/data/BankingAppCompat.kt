package com.flipafk.hub.data

/**
 * Danh mục & bộ nhận diện ứng dụng Ngân hàng, Ví điện tử, Chứng khoán và Định danh (VNeID/OTP) tại Việt Nam & Quốc tế.
 *
 * Khi mở hoặc chạy các ứng dụng này trên Màn hình ngoài Flex Window (Z Flip 5):
 * 1. Pixdesk tự động bật **Chế độ An toàn Ngân hàng (Banking Safe Mode)**:
 *    - Ẩn toàn bộ lớp phủ Accessibility / Overlay của Pixdesk (thanh điều hướng ảo, viên thuốc cạnh, bàn phím nổi, ngăn kéo nổi)
 *      để không kích hoạt cơ chế chặn chạm chống tapjacking (`filterTouchesWhenObscured`) của app ngân hàng.
 *    - Tuyệt đối không đọc cây giao diện (`event.source`) hay can thiệp hộp thoại OTP / Sinh trắc học / eKYC NFC.
 *    - Khởi chạy trực tiếp trên màn hình ngoài bằng cờ đơn nhiệm chuẩn (`NEW_TASK | RESET_TASK_IF_NEEDED`),
 *      KHÔNG ép `MULTIPLE_TASK` hay cửa sổ tự do freeform (vốn khiến app ngân hàng báo lỗi hoặc ép mở màn trong).
 * 2. Khi thoát khỏi app ngân hàng quay về màn hình chính, Pixdesk tự động khôi phục lại thanh công cụ mượt mà!
 */
object BankingAppCompat {

    const val RECOMMENDED_COVER_DPI = 250

    private val exactBankingPackages: Set<String> = setOf(
        // Ngân hàng lớn Việt Nam
        "com.VCB",
        "com.vcb.digibiz",
        "vn.com.techcombank.bb.app",
        "com.techcombank.bb.app",
        "com.mbmobile",
        "com.mbbank.biz",
        "com.vnpay.bidv",
        "com.vnpay.bidvsmartbanking",
        "com.vnpay.vpbankonline",
        "com.vpbank.neo",
        "com.vietinbank.ipay",
        "mobile.acb.com.vn",
        "com.acb.one",
        "com.tpb.mb.gprsandroid",
        "vn.tpb.mb.gprsandroid",
        "com.sacombank.ewallet",
        "com.sacombank.mbanking",
        "com.sacombank.mpay",
        "com.vib.myvib2",
        "com.vib.myvib",
        "com.vnpay.Agribank3g",
        "com.vnpay.agribank",
        "vn.shb.mbanking",
        "com.shb.mobile",
        "com.ocb.omni",
        "vn.com.ocb.omni",
        "com.vnpay.hdbank",
        "com.hdbank.mbanking",
        "vn.com.msb.smartBanking",
        "vn.com.seabank.mb1",
        "com.vnpay.eximbank",
        "com.vnpay.abbank",
        "com.vnpay.namabank",
        "com.vnpay.kienlongbank",
        "com.vnpay.vietabank",
        "com.vnpay.vietbank",
        "com.vnpay.ncb",
        "com.vnpay.baovietbank",
        "com.vnpay.saigonbank",
        "com.vnpay.scb",
        "com.lpbank.mbanking",
        "com.lienvietpostbank.lpb",
        "com.pvcombank.mb",
        "com.bacabank.mb",
        "com.woori.won.vn",
        "com.shinhan.global.vn.bank",
        "com.uob.mighty.vn",
        "com.hsbc.hsbcvietnam",
        "com.scb.retail.vn",
        "com.publicbank.vn",
        "com.vikkibank.app",
        "xyz.be.cake",
        "vn.timo.app",
        "vn.tnex.consumer",
        "com.lio.bank",

        // Ví điện tử & Thanh toán VN / Quốc tế
        "com.mservice.momotransfer",
        "vn.com.vng.zalopay",
        "com.bplus.vtpay",
        "com.vnpay.merchant",
        "com.vnpay.wallet",
        "com.airpay.mobile.vn",
        "com.shopeepay.vn",
        "com.vnpt.vnptpay",
        "com.mobifone.mobifonemoney",
        "com.samsung.android.spay",
        "com.google.android.apps.walletnfcrel",
        "com.paypal.android.p2pmobile",
        "com.revolut.revolut",
        "com.transferwise.android",

        // Định danh điện tử, Thuế, BHXH & OTP
        "com.vnid",
        "vn.gov.vneid",
        "vn.gov.gdt.etaxmobile",
        "com.bhxh.vssid",
        "com.google.android.apps.authenticator2",
        "com.azure.authenticator",
        "com.authy.authy",

        // Chứng khoán phổ biến tại VN
        "com.ssi.iboard",
        "vn.com.tcbs.tcinvest",
        "com.vps.smartone",
        "com.vndirect.dstock",
        "com.mbs.mobile",
        "com.hsc.one"
    )

    private val bankingKeywords: List<String> = listOf(
        "bank",
        "banking",
        "digibank",
        "mbanking",
        "smartbanking",
        "vnpay",
        "ebank",
        "momo",
        "zalopay",
        "viettelpay",
        "vtpay",
        "shopeepay",
        "vneid",
        "vnid",
        "smartotp",
        "softotp",
        "epass",
        "vetc",
        "spay",
        "wallet",
        "tcinvest",
        "smartone"
    )

    private val excludedNonBankingPrefixes: List<String> = listOf(
        "com.flipafk.hub",
        "com.android.systemui",
        "com.android.settings",
        "com.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.packageinstaller",
        "com.google.android.permissioncontroller",
        "com.samsung.accessibility",
        "com.samsung.android.settings",
        "com.samsung.android.permissioncontroller",
        "com.samsung.android.lool",
        "com.samsung.android.app.sublauncher",
        "com.samsung.android.app.aodservice",
        "com.samsung.android.multistar",
        "com.samsung.android.goodlock",
        "com.samsung.android.honeyboard",
        "com.google.android.inputmethod",
        "com.sec.android.app.launcher",
        "com.google.android.apps.maps",
        "com.google.android.apps.bard",
        "com.google.android.youtube",
        "com.facebook",
        "com.zing.zalo"
    )

    /**
     * Các gói hệ thống / Cài đặt / Trình cài đặt / Màn hình chính tuyệt đối KHÔNG BAO GIỜ bị coi là app chặn Trợ năng.
     */
    fun isSystemOrSettingsPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return true
        val lower = packageName.lowercase()
        return lower == "android" ||
            lower == "com.flipafk.hub" ||
            lower.startsWith("com.android.settings") ||
            lower.startsWith("com.android.systemui") ||
            lower.startsWith("com.android.packageinstaller") ||
            lower.startsWith("com.android.permissioncontroller") ||
            lower.startsWith("com.google.android.packageinstaller") ||
            lower.startsWith("com.google.android.permissioncontroller") ||
            lower.startsWith("com.samsung.accessibility") ||
            lower.startsWith("com.samsung.android.settings") ||
            lower.startsWith("com.samsung.android.permissioncontroller") ||
            lower.startsWith("com.samsung.android.lool") ||
            lower.startsWith("com.samsung.android.biometrics") ||
            lower.startsWith("com.samsung.android.app.sublauncher") ||
            lower.startsWith("com.samsung.android.app.aodservice") ||
            lower.startsWith("com.samsung.android.multistar") ||
            lower.startsWith("com.samsung.android.goodlock") ||
            lower.startsWith("com.samsung.android.honeyboard") ||
            lower.startsWith("com.google.android.inputmethod") ||
            lower.startsWith("com.sec.android.app.launcher")
    }

    private val antiCheatGamePackages: Set<String> = setOf(
        "com.garena.game.kgvn",
        "com.garena.game.kgtw",
        "com.garena.game.kgid",
        "com.dts.freefireth",
        "com.dts.freefiremax",
        "com.vng.pubgmobile",
        "com.tencent.ig",
        "com.pubg.krmobile",
        "com.mobile.legends",
        "com.vng.mlbbvn",
        "com.miHoYo.GenshinImpact",
        "com.HoYoverse.hkrpgoversea",
        "com.HoYoverse.Nap",
        "com.roblox.client",
        "com.riotgames.league.wildrift",
        "com.riotgames.league.wildriftvn",
        "com.riotgames.league.teamfighttactics",
        "com.activision.callofduty.shooter",
        "com.vng.codmvn",
        "com.ea.gp.fifamobile",
        "com.ea.gp.fcmobile",
        "com.nexon.fcm",
        "com.supercell.clashofclans",
        "com.supercell.brawlstars",
        "com.gameloft.android.ANMP.GloftA9HM",
        "com.kurogame.wutheringwaves.global",
        "com.vng.speedvn"
    )

    private val antiCheatGameKeywords: List<String> = listOf(
        "garena",
        "freefire",
        "pubg",
        "wildrift",
        "riotgames",
        "mihoyo",
        "hoyoverse",
        "vng.",
        "roblox",
        "mobile.legends",
        "mlbb",
        "codm",
        "fifamobile",
        "fcmobile",
        "kurogame"
    )

    /**
     * Kiểm tra gói [packageName] có phải ứng dụng ngân hàng / ví điện tử / tài chính / OTP nhạy cảm với lớp phủ hay không.
     */
    fun isBankingOrSensitiveApp(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (excludedNonBankingPrefixes.any { packageName.startsWith(it, ignoreCase = true) }) {
            return false
        }
        if (packageName in exactBankingPackages) return true
        val lower = packageName.lowercase()
        if (exactBankingPackages.any { it.equals(lower, ignoreCase = true) }) return true
        return bankingKeywords.any { kw -> lower.contains(kw) }
    }

    /**
     * Kiểm tra gói [packageName] có thường chặn hoặc yêu cầu tắt Trợ năng (Ngân hàng, Ví điện tử, VNeID, Chứng khoán, Game Anti-Cheat).
     */
    fun isAccessibilitySensitiveApp(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (isBankingOrSensitiveApp(packageName)) return true
        if (excludedNonBankingPrefixes.any { packageName.startsWith(it, ignoreCase = true) }) {
            return false
        }
        if (packageName in antiCheatGamePackages) return true
        val lower = packageName.lowercase()
        return antiCheatGameKeywords.any { kw -> lower.contains(kw) }
    }

    /**
     * Kiểm tra văn bản cảnh báo trên màn hình có phải thông báo yêu cầu tắt Trợ năng (Accessibility) hay không.
     */
    fun looksLikeAccessibilityBlockWarning(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val lower = text.lowercase()
        val hasAccessibilityTerm = lower.contains("trợ năng") ||
            lower.contains("tro nang") ||
            lower.contains("accessibility") ||
            lower.contains("dịch vụ hỗ trợ") ||
            lower.contains("hỗ trợ tiếp cận") ||
            lower.contains("pixdesk quick control")
        if (!hasAccessibilityTerm) return false
        return lower.contains("tắt") ||
            lower.contains("tat ") ||
            lower.contains("disable") ||
            lower.contains("turn off") ||
            lower.contains("không thể") ||
            lower.contains("bảo mật") ||
            lower.contains("security") ||
            lower.contains("vô hiệu") ||
            lower.contains("chặn") ||
            lower.contains("rủi ro") ||
            lower.contains("nguy cơ")
    }
}
