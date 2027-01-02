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
  let slot = nsh.progress * 4.0;
  let center = size * 0.5 + axis * ((slot - 2.0) * step) + axis.yx * uniforms.sway;
  let p = uv * size - center;
  let wide = uniforms.halfSpan;
  let tall = uniforms.halfDepth;
  let extent = mix(vec2f(tall), vec2f(wide), axis);

  // Capsule distance and outward normal, including its straight sides.
  let radius = min(wide, tall) * (1.0 - 0.15 * lift);
  let q = abs(p) - extent + vec2f(radius);
  let corner = max(q, vec2f(0.0));
  let len = length(corner);
  let edge = len + min(max(q.x, q.y), 0.0) - radius;
  if (edge > 9.0 || (lift < 0.001 && edge > 0.55)) { return original; }
  let n = sign(p) * corner / max(0.001, len);
  let mask = 1.0 - smoothstep(-0.55, 0.55, edge);
  let neutral = mix(vec3f(0.082, 0.102, 0.137), vec3f(1.0), uniforms.dark);
  let fill = mix(0.098, 0.165, uniforms.dark) * (1.0 - 0.65 * lift);
  let body = vec4f(neutral, mask * fill);
  if (lift < 0.001) { return over(original, body); }

  let falloff = 1.0 - smoothstep(-1.0, 7.0, edge - 2.0 * n.y);
  let shadow = vec4f(0.025, 0.038, 0.065, lift * (1.0 - mask) * falloff * mix(0.065, 0.24, uniforms.dark));
  if (edge > 0.55) { return over(original, shadow); }
  // Keep the face at its original scale. Ease in the pull at the rim so
  // a stroke stays connected as it crosses the boundary.
  let depth = max(-edge, 0.0);
  let bevel = smoothstep(0.0, 2.7, depth) * (1.0 - smoothstep(2.7, 12.0, depth));
  let amount = lift * mask;
  // Text stays in the lower half of each *button*, even if the glass is
  // pulled off-axis or dragged vertically on a landscape display.
  let rows = 1.0 + 4.0 * uniforms.vertical;
  let rowY = (fract(uv.y * rows) - 0.5) * size.y / rows;
  let label = smoothstep(1.0, 8.0, rowY);
  // The passing ends stretch the icon along the wall. Let the solid add
  // button pass through with a smaller displacement to preserve its outline.
  let side = dot(n, axis);
  let reach = clamp(dot(p, axis.yx) / tall * 1.6, -1.0, 1.0);
  let pull = axis * side * mix(5.2, 2.3, label)
    + axis.yx * (dot(n, axis.yx) * 1.1 + abs(side) * reach * mix(6.0, 2.4, label));
  let shift = pull * (amount * bevel) / size;
  let fromAdd = abs(dot(uv * size - size * 0.5, axis)) / step;
  let strength = mix(0.26, 1.0, smoothstep(0.4, 0.6, fromAdd));
  let ink = sample_content(uv - shift * strength * ${drag ? "1.0" : "0.5"});
  // At either end sample just inside the base. Otherwise the base's rim
  // gets drawn a second time inside the lifted glass.
  let inset = (axis * 16.0 + axis.yx * 4.0) / size;
  let under = ${drag ? "sample_backdrop(clamp(uv - shift, inset, vec2f(1.0) - inset))" : "vec4f(0.0)"};
  let clearance = dot(min(uv, vec2f(1.0) - uv) * size, axis);
  let film = vec4f(under.rgb, under.a * amount * mix(1.0, 0.55 + 0.22 * bevel, smoothstep(2.0, 16.0, clearance)));

  // A single fine highlight travels with the glass.
  let light = normalize(vec2f(-0.66 + 0.54 * (nsh.progress - 0.5), -0.80) + axis * (0.076 * uniforms.sway));
  let shine = pow(abs(dot(n, light)), 4.0);
  let hairline = 1.0 - smoothstep(0.1, 1.1, abs(depth - 0.6));
  let rim = vec4f(vec3f(1.0), amount * hairline * (0.22 + 0.55 * shine) * mix(1.0, 0.5, uniforms.dark) * (1.0 - 0.7 * ink.a));
  return over(rim, over(ink, over(film, over(body, shadow))));
}
`;

export const dockLens = lens(false);
export const dragLens = lens(true);
