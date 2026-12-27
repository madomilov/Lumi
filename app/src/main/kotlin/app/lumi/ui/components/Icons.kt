package app.lumi.ui.components

/** One drawn icon on a 24 grid. [strokes] are lines, [fills] are solid, [fillWhenOn] fills in when switched on. */
class LumiIcon internal constructor(
    internal val strokes: List<String> = emptyList(),
    internal val fills: List<String> = emptyList(),
    internal val fillWhenOn: List<String> = emptyList(),
)

/** The icons of the design, copied from design/lumi-prototype.html. */
object Icons {
    val Back = LumiIcon(strokes = listOf("M14.5 5L7.5 12L14.5 19"))
    val Next = LumiIcon(strokes = listOf("M9.5 5L16.5 12L9.5 19"))
    val Settings = LumiIcon(strokes = listOf("M4 7H13M19 7H20M4 17H5M11 17H20", "M13.5 4.5H18.5V9.5H13.5ZM5.5 14.5H10.5V19.5H5.5Z"))
    val Library = LumiIcon(strokes = listOf("M3.5 4H20.5V11.5L3.5 9ZM3.5 12.8L11 13.9V20H3.5ZM14.5 14.4L20.5 15.3V20H14.5Z"))
    val Search = LumiIcon(strokes = listOf("M15.8 15.8L20.5 20.5M10.5 4A6.5 6.5 0 1 0 10.5 17A6.5 6.5 0 1 0 10.5 4Z"))
    val Download = LumiIcon(strokes = listOf("M12 3.5V14.5M7.5 10.5L12 15L16.5 10.5M4 20H20"))
    val Source = LumiIcon(strokes = listOf("M8.5 3.5V8M15.5 3.5V8M5.5 8.5H18.5V12C18.5 15 16 17 12 17C8 17 5.5 15 5.5 12ZM12 17.5V21"))
    val Pin = LumiIcon(fillWhenOn = listOf("M8 3.5H16L15 10L18 14H6L9 10ZM12 14V21"))
    val Bell = LumiIcon(fillWhenOn = listOf("M6 16.5V10.5C6 7 8.5 4.5 12 4.5C15.5 4.5 18 7 18 10.5V16.5L19.5 18H4.5ZM10 20.8H14"))
    val Check = LumiIcon(strokes = listOf("M4.5 12.5L9.5 17.5L19.5 6.5"))
    val Plus = LumiIcon(strokes = listOf("M12 5V19M5 12H19"))
    val More = LumiIcon(fills = listOf("M10.4 4H13.6V7.2H10.4ZM10.4 10.4H13.6V13.6H10.4ZM10.4 16.8H13.6V20H10.4Z"))
    val Close = LumiIcon(strokes = listOf("M6 6L18 18M18 6L6 18"))
    val Bookmark = LumiIcon(fillWhenOn = listOf("M6.5 3.5H17.5V20.5L12 16L6.5 20.5Z"))
    val Jar = LumiIcon(strokes = listOf("M7 3.5H17M8 4V7L5.5 10V20.5H18.5V10L16 7V4M5.5 14Q8.7 12 12 14T18.5 14"))
    val Drop = LumiIcon(strokes = listOf("M5 3.5H14V12.5H5ZM17 5V14M13.5 11L17 14.5L20.5 11M4 20.5H20"))
    val Up = LumiIcon(strokes = listOf("M4 20.5H20M12 16V4M6.5 9.5L12 4L17.5 9.5"))
    val Number = LumiIcon(strokes = listOf("M9.5 3.5L7.5 20.5M16.5 3.5L14.5 20.5M4 9H20.5M3.5 15H20"))
    val Play = LumiIcon(fills = listOf("M7 4.5L19 12L7 19.5Z"))
    val Pause = LumiIcon(fills = listOf("M6.5 5H10V19H6.5ZM14 5H17.5V19H14Z"))
    val Tune = LumiIcon(strokes = listOf("M4 6H20M4 12H20M4 18H20"), fills = listOf("M7 3.5H10.5V8.5H7ZM14 9.5H17.5V14.5H14ZM8.5 15.5H12V20.5H8.5Z"))
    val Phone = LumiIcon(strokes = listOf("M7 3.5H17V20.5H7ZM10.5 17.5H13.5"))
    val Refresh = LumiIcon(strokes = listOf("M19.5 5V10H14.5M19 10A7.5 7.5 0 1 0 19.5 14"))
    val List = LumiIcon(strokes = listOf("M4 6H20M4 12H20M4 18H14"))
    val Sort = LumiIcon(strokes = listOf("M7.5 5V19M4 15.5L7.5 19L11 15.5M16.5 19V5M13 8.5L16.5 5L20 8.5"))
    val Folder = LumiIcon(strokes = listOf("M3.5 6H10L12 8.5H20.5V19H3.5Z"))
    val Trash = LumiIcon(strokes = listOf("M4.5 6.5H19.5M9 6V3.5H15V6M6.5 7L7.5 20.5H16.5L17.5 7"))
}
