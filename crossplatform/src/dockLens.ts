// The tint, shadow, rim and refraction share one distance field. A separate
// moving View can be composited a frame ahead of the shader during a long tap.
// A tap needs no backdrop texture. At rest only the tint is drawn.
const lens = (drag: boolean) => `
struct Uniforms {
  lift: f32,
  sway: f32,
  halfSpan: f32,
  halfDepth: f32,
  vertical: f32,
  dark: f32,
}

fn over(front: vec4f, back: vec4f) -> vec4f {
  let exposed = back.a * (1.0 - front.a);
  let a = front.a + exposed;
  return vec4f((front.rgb * front.a + back.rgb * exposed) / max(a, 0.0001), a);
}

fn shade(uv: vec2f) -> vec4f {
  let original = sample_content(uv);
  let lift = clamp(uniforms.lift, 0.0, 1.0);

  let size = nsh.size;
  let axis = vec2f(1.0 - uniforms.vertical, uniforms.vertical);
  let step = dot(size, axis) / 5.0;
  let slot = clamp(nsh.progress, 0.0, 1.0) * 4.0;
  let center = size * 0.5 + axis * ((slot - 2.0) * step) + axis.yx * uniforms.sway;
  let p = uv * size - center;
  let wide = uniforms.halfSpan;
  let tall = uniforms.halfDepth;
  let extent = mix(vec2f(tall), vec2f(wide), axis);

  // Capsule distance and outward normal, including its straight sides.
  let radius = min(wide, tall);
  let q = abs(p) - extent + vec2f(radius);
  let corner = max(q, vec2f(0.0));
  let len = length(corner);
  let edge = len + min(max(q.x, q.y), 0.0) - radius;
  if (edge > 15.0 || (lift < 0.001 && edge > 0.55)) { return original; }
  let n = sign(p) * corner / max(0.001, len);
  let mask = 1.0 - smoothstep(-0.55, 0.55, edge);
  let neutral = mix(vec3f(0.082, 0.102, 0.137), vec3f(1.0), uniforms.dark);
  let fill = mix(0.098, 0.165, uniforms.dark) * (1.0 - 0.65 * lift);
  let body = vec4f(neutral, mask * fill);
  if (lift < 0.001) { return over(original, body); }

  let falloff = 1.0 - smoothstep(-2.0, 12.0, edge - 3.0 * n.y);
  let shadow = vec4f(0.025, 0.038, 0.065, lift * (1.0 - mask) * falloff * mix(0.105, 0.39, uniforms.dark));
  if (edge > 0.55) { return over(original, shadow); }
  let depth = max(-edge, 0.0);
  let bevel = 1.0 - smoothstep(0.0, 11.0, depth);

  // Magnify the centre. Ease the displacement back to zero right at the
  // silhouette so the strokes of a label can cross the rim continuously.
  let shoulder = smoothstep(0.0, 4.0, depth) * bevel;
  // Text stays in the lower half of each *button*, even if the glass is
  // pulled off-axis or dragged vertically on a landscape display.
  let rows = 1.0 + 4.0 * uniforms.vertical;
  let rowY = (fract(uv.y * rows) - 0.5) * size.y / rows;
  let label = smoothstep(1.0, 8.0, rowY);
  let glyphBend = n * (5.6 * shoulder) - p * (0.104 * (1.0 - bevel));
  let textBend = n * (0.85 * shoulder) - p * (0.085 * smoothstep(0.0, 21.0, depth));
  let bend = mix(glyphBend, textBend, label);
  // During a tap the whole page behind the dock changes. Limit refraction
  // to the glyphs and soften the split while the lens passes several icons.
  let power = lift * ${drag ? "1.0" : "0.55"};
  let at = uv + power * bend / size;
  let delta = n * ((1.42 - 1.12 * label) * power * shoulder) / size;
  let c = sample_content(at);
  let r = sample_content(at + delta);
  let b = sample_content(at - delta);
  let alpha = max(r.a, max(c.a, b.a));
  let paper = mix(0.985, 0.095, uniforms.dark);
  let split = vec3f(r.r * r.a, c.g * c.a, b.b * b.a)
    + (vec3f(alpha) - vec3f(r.a, c.a, b.a)) * paper;
  let ink = mix(c.rgb * c.a + vec3f((alpha - c.a) * paper), split, 0.62);

  // Light grazes the top left. The opposite side catches a second, cooler
  // line of light. Keep these arcs independent of the brightness of the page.
  let light = normalize(vec2f(-0.66 + 0.54 * (nsh.progress - 0.5), -0.80) + axis * (0.076 * uniforms.sway));
  let angle = dot(n, light);
  let shine = pow(abs(angle), 4.0);
  let hairline = 1.0 - smoothstep(0.24, 1.24, abs(depth - 0.83));
  let inner = 1.0 - smoothstep(0.0, 2.7, abs(depth - 2.65));
  let shadeAlpha = (0.035 * bevel + inner * (0.13 - 0.09 * shine)) * (1.0 - alpha);
  let tint = mix(vec3f(0.22, 0.29, 0.35), vec3f(0.74, 0.79, 0.87), uniforms.dark);
  let reflection = (hairline * (0.36 + 0.60 * shine) + 0.39 * shoulder * shine) * (1.0 - 0.68 * alpha);
  let rim = mix(vec3f(0.64, 0.90, 1.0), vec3f(1.0), 0.5 + 0.5 * angle);
  let under = ${drag ? "sample_backdrop(uv + lift * (n * (9.0 * bevel) - p * 0.15) / size)" : "vec4f(0.0)"};
  // A grazing ray can pick up a narrow reflection of the next icon before
  // the main lens reaches it. Keep that reflection away from the labels.
  let echo = ${drag ? "sample_content(uv + n * (13.0 * bevel) / size)" : "vec4f(0.0)"};
  let reflected = echo.a * (0.48 * inner * (1.0 - label)) * (1.0 - alpha - shadeAlpha);
  let transmission = under.a * (0.65 + 0.25 * bevel) * (1.0 - alpha - shadeAlpha - reflected);
  let amount = lift * mask;
  let a = mix(original.a, mix(alpha + shadeAlpha + reflected + transmission, 1.0, reflection), amount);
  let surface = ink + tint * shadeAlpha + echo.rgb * reflected + under.rgb * transmission;
  let rgb = mix(original.rgb * original.a, mix(surface, rim, reflection), amount);
  return over(vec4f(rgb / max(a, 0.0001), a), over(body, shadow));
}
`;

export const dockLens = lens(false);
export const dragLens = lens(true);
