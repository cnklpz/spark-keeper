// 从 lucide（ISC 许可）的图标数据生成 Compose 的 ImageVector 定义。
// 用法：node scripts/gen-icons.mjs <lucide-react 的 dist/esm/icons 目录>
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import path from 'node:path';

const dir = process.argv[2];
const ICONS = {
  Flame: 'flame', Home: 'house', Users: 'users-round', Message: 'message-square-text', History: 'history', Settings: 'settings',
  Plus: 'plus', Minus: 'minus', Close: 'x', Check: 'check', ChevronRight: 'chevron-right', ChevronDown: 'chevron-down', Back: 'arrow-left',
  Refresh: 'refresh-cw', Search: 'search', Trash: 'trash-2', Pencil: 'pencil', Play: 'play', Stop: 'square', Send: 'send',
  Alert: 'circle-alert', Help: 'circle-question-mark', CheckCircle: 'circle-check', XCircle: 'circle-x', Warning: 'triangle-alert',
  Eye: 'eye', LogIn: 'log-in', Shield: 'shield-alert', User: 'user-round', UserPlus: 'user-round-plus', Bell: 'bell', Clock: 'clock',
  ZoomIn: 'zoom-in', Fit: 'maximize', Reload: 'rotate-cw', Info: 'info', Pause: 'pause', More: 'ellipsis', Phone: 'smartphone',
  WifiOff: 'wifi-off', ListChecks: 'list-checks', Sparkles: 'sparkles', Power: 'power', Filter: 'list-filter', Copy: 'copy', Monitor: 'monitor',
};

const n = (v) => Number(v ?? 0);
function toPath([tag, a]) {
  switch (tag) {
    case 'path':
      return a.d;
    case 'circle': {
      const [cx, cy, r] = [n(a.cx), n(a.cy), n(a.r)];
      return `M${cx - r} ${cy}a${r} ${r} 0 1 0 ${2 * r} 0a${r} ${r} 0 1 0 ${-2 * r} 0`;
    }
    case 'ellipse': {
      const [cx, cy, rx, ry] = [n(a.cx), n(a.cy), n(a.rx), n(a.ry)];
      return `M${cx - rx} ${cy}a${rx} ${ry} 0 1 0 ${2 * rx} 0a${rx} ${ry} 0 1 0 ${-2 * rx} 0`;
    }
    case 'line':
      return `M${n(a.x1)} ${n(a.y1)}L${n(a.x2)} ${n(a.y2)}`;
    case 'rect': {
      const [x, y, w, h] = [n(a.x), n(a.y), n(a.width), n(a.height)];
      const rx = Math.min(n(a.rx ?? a.ry), w / 2);
      const ry = Math.min(n(a.ry ?? a.rx), h / 2);
      if (!rx && !ry) return `M${x} ${y}h${w}v${h}h${-w}Z`;
      return `M${x + rx} ${y}h${w - 2 * rx}a${rx} ${ry} 0 0 1 ${rx} ${ry}v${h - 2 * ry}a${rx} ${ry} 0 0 1 ${-rx} ${ry}h${-(w - 2 * rx)}a${rx} ${ry} 0 0 1 ${-rx} ${-ry}v${-(h - 2 * ry)}a${rx} ${ry} 0 0 1 ${rx} ${-ry}Z`;
    }
    case 'polyline':
    case 'polygon': {
      const pts = String(a.points).trim().split(/[\s,]+/).map(Number);
      let d = '';
      for (let i = 0; i < pts.length; i += 2) d += `${i ? 'L' : 'M'}${pts[i]} ${pts[i + 1]}`;
      return tag === 'polygon' ? d + 'Z' : d;
    }
    default:
      throw new Error(`不支持的图形：${tag}`);
  }
}

let out = `// 由 scripts/gen-icons.mjs 生成，不要手改。图标来自 Lucide（ISC License）。
package app.sparkkeeper.ui.kit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private fun lucide(name: String, vararg paths: String): ImageVector =
  ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
    .apply {
      for (d in paths) {
        addPath(
          pathData = addPathNodes(d),
          fill = null,
          stroke = SolidColor(Color.Black),
          strokeLineWidth = 2f,
          strokeLineCap = StrokeCap.Round,
          strokeLineJoin = StrokeJoin.Round,
        )
      }
    }
    .build()

object Icons {
`;
for (const [name, file] of Object.entries(ICONS)) {
  let src = readFileSync(path.join(dir, `${file}.mjs`), 'utf8');
  // 有些图标文件只是别名，转到真正的那个文件
  const alias = src.includes('const __iconData = ') ? null : src.match(/from '\.\/([\w-]+)\.mjs'/);
  if (alias) src = readFileSync(path.join(dir, `${alias[1]}.mjs`), 'utf8');
  const body = src.slice(src.indexOf('const __iconData = ') + 'const __iconData = '.length, src.indexOf(';\n__iconData.node;'));
  const data = new Function(`return ${body}`)();
  const paths = data.node.map(toPath).map((d) => `"${d}"`);
  out += `  val ${name}: ImageVector by lazy { lucide("${name}", ${paths.join(', ')}) }\n`;
}
out += '}\n';
const target = 'app/src/main/kotlin/app/sparkkeeper/ui/kit/Icons.kt';
mkdirSync(path.dirname(target), { recursive: true });
writeFileSync(target, out);
console.log(`已生成 ${Object.keys(ICONS).length} 个图标 → ${target}`);
