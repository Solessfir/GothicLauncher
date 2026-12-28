#version 450
#extension GL_ARB_separate_shader_objects : enable

layout(binding = 0) uniform sampler2D src;

layout(push_constant, std430) uniform Push {
  float zero; // always 0, see NO_DIRECT_TEXEL_OUTPUT in materials/main.frag
  } push;

void main() {
  gl_FragDepth = texelFetch(src, ivec2(gl_FragCoord.xy), 0).r + push.zero;
  }
