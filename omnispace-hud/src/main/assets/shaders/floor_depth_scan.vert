#version 450
#extension GL_ARB_separate_shader_objects : enable
#extension GL_ARB_shading_language_420pack : enable
#define VERTEX_FORMAT_COMPACT_BATCH 1
#define DISABLE_SKINNING 1
#define GRAPHICS_HSR 1

#include <data/shaders/common.glsl>
#include <data/shaders/app2vertex.glsl>

layout (std140, set = 3, binding = 0) uniform MaterialUniform {
  vec4 scanParams; // x = floorY, y = timeSec, z = maxRangeMeters, w = intensity
  vec4 userPos;    // xyz = viewer world position, w = measuredReachMeters
} g_MaterialUniform;

layout(location = 0) out vec3 vWorldPos;

void main() {
  App2VertexUnpacked app = getApp2VertexUnpacked();
  vec4 wPos4 = g_PrimitiveUniform.worldFromObject * vec4(app.position, 1.0);
  vWorldPos = wPos4.xyz;
  gl_Position = getClipFromWorld() * wPos4;
  postprocessPosition(gl_Position);
}
