package vn.thucungnoi.app

enum class Ears { POINTY, FLOPPY, ROUND, FOLDED, NONE }
enum class Tail { LONG, WAG, NONE, CURLY, STUB, RINGED }
enum class Mark { NONE, STRIPES, PATCHES, SPOTS }

/** Một bộ lông: màu chính, màu bụng và mõm, màu hoa văn, màu nét. */
class Coat(
    val label: String,
    val base: Int,
    val light: Int,
    val accent: Int,
    val mark: Mark = Mark.NONE,
    val ink: Int = 0xFF3A2A20.toInt(),
    val eye: Int = 0xFF2B1F18.toInt(),
)

/** Tốc độ [walk] và [run] tính bằng dp mỗi giây. */
enum class Species(
    val label: String,
    val ears: Ears,
    val tail: Tail,
    val walk: Float,
    val run: Float,
    val coats: List<Coat>,
) {
    CAT("Mèo", Ears.POINTY, Tail.LONG, 60f, 430f, listOf(
        Coat("Mướp vàng", 0xFFF2A65A.toInt(), 0xFFFFF0DC.toInt(), 0xFFD07F36.toInt(), Mark.STRIPES),
        Coat("Mướp xám", 0xFFA7B0B5.toInt(), 0xFFF1F3F3.toInt(), 0xFF6F7B82.toInt(), Mark.STRIPES),
        Coat("Tam thể", 0xFFFFF6EA.toInt(), 0xFFFFFFFF.toInt(), 0xFFE08E45.toInt(), Mark.PATCHES),
        Coat("Mun", 0xFF45434D.toInt(), 0xFF6A6773.toInt(), 0xFF2F2D35.toInt(), ink = 0xFF1C1A20.toInt(), eye = 0xFFFFD35C.toInt()),
    )),
    DOG("Chó", Ears.FLOPPY, Tail.WAG, 72f, 460f, listOf(
        Coat("Vàng", 0xFFE8BC74.toInt(), 0xFFFFF1D6.toInt(), 0xFFB98640.toInt()),
        Coat("Đốm", 0xFFFBF7F0.toInt(), 0xFFFFFFFF.toInt(), 0xFF4B4340.toInt(), Mark.SPOTS),
        Coat("Sô-cô-la", 0xFF8A5A3C.toInt(), 0xFFD9B08C.toInt(), 0xFF62402B.toInt()),
        Coat("Nhị thể", 0xFFFFF6EA.toInt(), 0xFFFFFFFF.toInt(), 0xFFB9743A.toInt(), Mark.PATCHES),
    )),
    CAPYBARA("Capybara", Ears.ROUND, Tail.NONE, 34f, 230f, listOf(
        Coat("Nâu đất", 0xFFB07F56.toInt(), 0xFFCFA57D.toInt(), 0xFF7C5638.toInt()),
        Coat("Mật ong", 0xFFD9A866.toInt(), 0xFFF0CE9B.toInt(), 0xFFA67640.toInt()),
    )),
    PIG("Lợn", Ears.FOLDED, Tail.CURLY, 50f, 330f, listOf(
        Coat("Hồng", 0xFFF7B7BC.toInt(), 0xFFFFDDDD.toInt(), 0xFFE58B95.toInt(), ink = 0xFF7A3F48.toInt()),
        Coat("Đốm đen", 0xFFFAD2D2.toInt(), 0xFFFFE9E6.toInt(), 0xFF5A4A4E.toInt(), Mark.SPOTS, ink = 0xFF5E383F.toInt()),
    )),
    PENGUIN("Cánh cụt", Ears.NONE, Tail.STUB, 38f, 380f, listOf(
        Coat("Xanh đêm", 0xFF3E4A63.toInt(), 0xFFFDFBF5.toInt(), 0xFFF6A53C.toInt(), ink = 0xFF222A3B.toInt()),
        Coat("Xanh băng", 0xFF6FA6C9.toInt(), 0xFFFDFBF5.toInt(), 0xFFF6A53C.toInt(), ink = 0xFF2F4F66.toInt()),
    )),
    RACCOON("Gấu mèo", Ears.ROUND, Tail.RINGED, 56f, 390f, listOf(
        Coat("Xám", 0xFF9C9A9B.toInt(), 0xFFF4F0EA.toInt(), 0xFF4A464A.toInt()),
        Coat("Hung", 0xFFC98F62.toInt(), 0xFFFFF0DF.toInt(), 0xFF6B4330.toInt()),
    ));
}
