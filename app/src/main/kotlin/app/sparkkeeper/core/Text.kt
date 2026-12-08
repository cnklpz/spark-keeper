package app.sparkkeeper.core

import java.text.Normalizer

object TextMatch {
  private val whitespace = Regex("\\s+")
  private val bracketCode = Regex("\\[[^\\[\\]]{1,8}]")

  /** 去掉空白、统一全角半角，用来比较"页面上读到的文字"和"想发的文字" */
  fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC).replace(whitespace, "")

  /**
   * 在 normalize 的基础上再去掉表情和 [表情] 代码：抖音的输入框和聊天气泡可能把它们渲染成图片，
   * 这时读回来的文字里没有它们，按原文逐字比较会误判成"没输进去""没发出去"。
   */
  fun plain(text: String): String {
    val base = normalize(text).replace(bracketCode, "")
    val out = StringBuilder(base.length)
    var i = 0
    while (i < base.length) {
      val cp = base.codePointAt(i)
      if (!isPictograph(cp)) out.appendCodePoint(cp)
      i += Character.charCount(cp)
    }
    return out.toString()
  }

  private fun isPictograph(cp: Int): Boolean =
    cp in 0x1F000..0x1FAFF ||
      cp in 0x2600..0x27BF ||
      cp in 0x2300..0x23FF ||
      cp in 0x2B00..0x2BFF ||
      cp in 0x2190..0x21FF ||
      cp in 0x25A0..0x25FF ||
      cp in 0x2900..0x297F ||
      cp in 0xE0020..0xE007F ||
      cp == 0xFE0F || cp == 0xFE0E || cp == 0x200D || cp == 0x20E3 ||
      cp == 0x00A9 || cp == 0x00AE || cp == 0x203C || cp == 0x2049 || cp == 0x2122 || cp == 0x2139 ||
      cp == 0x24C2 || cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299

  /** 第一个"字"（处理了表情这种占两个 char 的情况），用来画头像里的首字 */
  fun initial(name: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return "?"
    val cp = trimmed.codePointAt(0)
    return String(Character.toChars(cp)).uppercase()
  }
}
