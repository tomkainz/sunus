package de.tomkainz.sonoslive

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

// A fine grid of dots that sound runs through: every ping of the room measurement is a ring of
// light that leaves the speaker, pushes the dots along and comes back from the walls. Drawn by
// the graphics chip in one go (since Android 13; before that plain rings are drawn, see PingStage).

internal val dotsPossible: Boolean
    @ChecksSdkIntAtLeast(api = 33) get() = Build.VERSION.SDK_INT >= 33

@RequiresApi(33)
internal class Dots {
    private val shader = RuntimeShader(CODE)
    private val brush = ShaderBrush(shader)

    /** Rings that left [from] so many seconds ago as [ages] says (negative: none), [speed] in pixels a second. */
    fun DrawScope.draw(from: Offset, ages: FloatArray, speed: Float, power: Float, ink: Color) {
        shader.setFloatUniform("area", size.width, size.height)
        shader.setFloatUniform("from", from.x, from.y)
        shader.setFloatUniform("age", ages[0], ages[1], ages[2])
        shader.setFloatUniform("speed", speed)
        shader.setFloatUniform("width", 20.dp.toPx())
        shader.setFloatUniform("gap", 8.dp.toPx())
        shader.setFloatUniform("point", 1.05.dp.toPx())
        shader.setFloatUniform("power", power)
        shader.setColorUniform("ink", ink.toArgb())
        drawRect(brush)
    }

    private companion object {
        const val CODE = """
            uniform float2 area;
            uniform float2 from;
            uniform float3 age;
            uniform float speed;
            uniform float width;
            uniform float gap;
            uniform float point;
            uniform float power;
            layout(color) uniform half4 ink;

            float ring(float d, float t) {
                if (t < 0.0 || t > 2.4) return 0.0;
                float x = (d - t * speed) / width;
                // Steep in front, with a softer tail.
                float shape = x > 0.0 ? exp(-x * x * 2.5) : exp(-x * x * 0.55);
                return shape * (1.0 - smoothstep(0.8, 2.4, t));
            }

            float rings(float d) {
                return max(ring(d, age.x), max(ring(d, age.y), ring(d, age.z)));
            }

            half4 main(float2 p) {
                float2 q = p - from;
                float d = max(length(q), 1.0);
                float direct = rings(d);
                // A wall throws sound back as if there were a second speaker behind it.
                float back = rings(length(p - float2(2.0 * area.x - from.x, from.y)));
                back = max(back, rings(length(p - float2(from.x, -from.y))));
                back = max(back, rings(length(p - float2(from.x, 2.0 * area.y - from.y))));
                float light = max(direct, back * 0.42) * power;
                float2 at = p - (q / d) * direct * power * gap * 0.45;
                float rowHeight = gap * 0.866;
                float row = floor(at.y / rowHeight);
                float2 cell = float2(at.x / gap + 0.5 * mod(row, 2.0), at.y / rowHeight);
                float2 off = (fract(cell) - 0.5) * float2(gap, rowHeight);
                float r = point * (0.7 + 0.75 * light);
                float seen = 1.0 - smoothstep(r - 0.8, r + 0.8, length(off));
                // The grid fades towards the edges.
                float2 edge = min(p, area - p) / (gap * 2.5);
                float a = seen * (0.16 + 0.84 * light) * clamp(min(edge.x, edge.y), 0.0, 1.0);
                return half4(ink.rgb * a, a);
            }
        """
    }
}
