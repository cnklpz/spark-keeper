package app.sparkkeeper.ui.kit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Icons.kt 里没有的图标（自己画，风格和 Lucide 一致） */
object ExtraIcons {
  /** 实心火焰：有火花的好友 */
  val FlameFilled: ImageVector by lazy {
    ImageVector.Builder("FlameFilled", 24.dp, 24.dp, 24f, 24f)
      .apply {
        addPath(
          pathData = addPathNodes("M12 3q1 4 4 6.5t3 5.5a1 1 0 0 1-14 0 5 5 0 0 1 1-3 1 1 0 0 0 5 0c0-2-1.5-3-1.5-5q0-2 2.5-4"),
          fill = SolidColor(Color.Black),
          stroke = SolidColor(Color.Black),
          strokeLineWidth = 2f,
          strokeLineCap = StrokeCap.Round,
          strokeLineJoin = StrokeJoin.Round,
        )
      }
      .build()
  }

  /** 实心小方块：停止（描边方块容易被看成复选框） */
  val StopFilled: ImageVector by lazy {
    ImageVector.Builder("StopFilled", 24.dp, 24.dp, 24f, 24f)
      .apply { addPath(pathData = addPathNodes("M8 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1 -2 2h-8a2 2 0 0 1 -2 -2v-8a2 2 0 0 1 2 -2Z"), fill = SolidColor(Color.Black)) }
      .build()
  }
}
