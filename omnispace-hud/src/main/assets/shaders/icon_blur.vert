#version 450
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#define VERTEX_FORMAT_COMPACT_BATCH 1
#define DISABLE_SKINNING 1
#define GRAPHICS_HSR 1

#include <data/shaders/common.glsl>
#include <data/shaders/app2vertex.glsl>

layout (std140, set = 3, binding = 0) uniform MaterialUniform {
  vec4 tintAlpha;
  vec4 blurParams;
} g_MaterialUniform;

layout(location = 0) out struct {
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

void main() {
  App2VertexUnpacked app = getApp2VertexUnpacked();
  vertexOut.color = color;
  vertexOut.albedoCoord = app.uv;
  vertexOut.roughnessMetallicCoord = app.uv;
  vertexOut.emissiveCoord = app.uv;
  vertexOut.occlusionCoord = app.uv;
  vertexOut.normalCoord = app.uv;
  vertexOut.lighting = app.incomingLighting;

  vec4 wPos4 = g_PrimitiveUniform.worldFromObject * vec4(app.position, 1.0f);
  vertexOut.worldNormal = normalize((transpose(g_PrimitiveUniform.objectFromWorld) * vec4(app.normal, 0.0f)).xyz);
  vertexOut.worldPosition = wPos4.xyz;
  gl_Position = getClipFromWorld() * wPos4;
  postprocessPosition(gl_Position);
}
