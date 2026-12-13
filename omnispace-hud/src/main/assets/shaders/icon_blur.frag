#version 450
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#define GRAPHICS_HSR 1

layout (std140, set = 3, binding = 0) uniform MaterialUniform {
  vec4 tintAlpha;
  vec4 blurParams;
} g_MaterialUniform;

layout (set = 3, binding = 1) uniform sampler2D albedoSampler;

layout (location = 0) in struct {
  vec4 color;
  vec2 albedoCoord;
  vec2 roughnessMetallicCoord;
  vec2 emissiveCoord;
  vec2 occlusionCoord;
  vec2 normalCoord;
  vec3 lighting;
  vec3 worldNormal;
  vec3 worldPosition;
} vertexOut;

layout (location = 0) out vec4 outColor;

void main() {
  vec2 uv = vertexOut.albedoCoord;
  float r = max(g_MaterialUniform.blurParams.x, 0.0);
  vec4 col;
  if (r <= 0.0005) {
    col = texture(albedoSampler, uv);
  } else {
    // 13-tap continuous radial Gaussian disk blur (zero step artifacts)
    vec4 sum = texture(albedoSampler, uv) * 0.16;
    const float w1 = 0.085;
    const float w2 = 0.0625;
    float r1 = r * 0.45;
    sum += texture(albedoSampler, clamp(uv + vec2( r1,  0.0), 0.0, 1.0)) * w1;
    sum += texture(albedoSampler, clamp(uv + vec2(-r1,  0.0), 0.0, 1.0)) * w1;
    sum += texture(albedoSampler, clamp(uv + vec2( 0.0,  r1), 0.0, 1.0)) * w1;
    sum += texture(albedoSampler, clamp(uv + vec2( 0.0, -r1), 0.0, 1.0)) * w1;
    float d = r * 0.70710678;
    sum += texture(albedoSampler, clamp(uv + vec2( r,   0.0), 0.0, 1.0)) * w2;
    sum += texture(albedoSampler, clamp(uv + vec2(-r,   0.0), 0.0, 1.0)) * w2;
    sum += texture(albedoSampler, clamp(uv + vec2( 0.0,  r ), 0.0, 1.0)) * w2;
    sum += texture(albedoSampler, clamp(uv + vec2( 0.0, -r ), 0.0, 1.0)) * w2;
    sum += texture(albedoSampler, clamp(uv + vec2( d,    d ), 0.0, 1.0)) * w2;
    sum += texture(albedoSampler, clamp(uv + vec2(-d,    d ), 0.0, 1.0)) * w2;
    sum += texture(albedoSampler, clamp(uv + vec2( d,   -d ), 0.0, 1.0)) * w2;
    sum += texture(albedoSampler, clamp(uv + vec2(-d,   -d ), 0.0, 1.0)) * w2;
    col = sum;
  }
  vec4 ta = g_MaterialUniform.tintAlpha;
  outColor = vec4(col.rgb * ta.rgb * ta.a, col.a * ta.a);
}
