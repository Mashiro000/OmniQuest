#version 450
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#define GRAPHICS_HSR 1

layout (std140, set = 3, binding = 0) uniform MaterialUniform {
  vec4 scanParams; // x = floorY, y = timeSec, z = maxRangeMeters, w = intensity
  vec4 userPos;    // xyz = viewer world position, w = measuredReachMeters
} g_MaterialUniform;

layout(location = 0) in vec3 vWorldPos;

layout (location = 0) out vec4 outColor;

void main() {
  float intensity = g_MaterialUniform.scanParams.w;
  if (intensity <= 0.001) {
    outColor = vec4(0.0);
    return;
  }

  // Radial XZ distance from user's feet in LOCAL_FLOOR
  float distXZ = length(vWorldPos.xz - g_MaterialUniform.userPos.xz);
  float maxRange = max(g_MaterialUniform.scanParams.z, 1.5);
  float nearFade = smoothstep(0.25, 0.55, distXZ);
  float farFade = 1.0 - smoothstep(maxRange - 0.85, maxRange, distXZ);
  float radialMask = nearFade * farFade;
  if (radialMask <= 0.001) {
    outColor = vec4(0.0);
    return;
  }

  // Smooth multi-stop color gradient (zero grid lines)
  float t = clamp(distXZ / maxRange, 0.0, 1.0);
  vec3 colNear = vec3(0.05, 0.45, 0.72); // translucent cyan-blue
  vec3 colMid  = vec3(0.24, 0.28, 0.82); // soft blue-violet
  vec3 colFar  = vec3(0.84, 0.30, 0.62); // luminous magenta-coral frontier
  vec3 baseColor = (t < 0.55)
    ? mix(colNear, colMid, smoothstep(0.0, 0.55, t))
    : mix(colMid, colFar, smoothstep(0.55, 1.0, t));

  // Continuous outward optical scan wave
  float timeSec = g_MaterialUniform.scanParams.y;
  float waveRadius = mod(timeSec * 1.45, maxRange);
  float waveDist = abs(distXZ - waveRadius);
  float waveGlow = exp(-(waveDist * waveDist) / (0.22 * 0.22));
  vec3 waveColor = mix(vec3(0.20, 0.80, 1.0), vec3(0.95, 0.46, 0.82), t);

  // Soft highlight band at the farthest real-time reach
  float reach = max(g_MaterialUniform.userPos.w, 1.0);
  float frontierDist = abs(distXZ - reach);
  float frontierGlow = exp(-(frontierDist * frontierDist) / (0.15 * 0.15));

  float mask = radialMask * intensity;
  vec3 finalRgb = (baseColor * 0.34 + waveColor * waveGlow * 0.52 + vec3(1.0, 0.60, 0.38) * frontierGlow * 0.45) * mask;

  // Keep alpha proportional to glow (< 0.50) so passthrough floor texture remains clearly visible underneath
  float lum = max(finalRgb.r, max(finalRgb.g, finalRgb.b));
  float outAlpha = clamp(lum * 0.72, 0.0, 0.48);
  outColor = vec4(finalRgb, outAlpha);
}
