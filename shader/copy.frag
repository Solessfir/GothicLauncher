#version 450
#extension GL_ARB_separate_shader_objects : enable

layout(binding = 0) uniform sampler2D src;

layout(push_constant, std430) uniform Push {
  float zero; // always 0, see NO_DIRECT_TEXEL_OUTPUT in materials/main.frag
  } push;

layout(location = 0) out vec4 outColor;

void main() {
  outColor = texelFetch(src, ivec2(gl_FragCoord.xy), 0) + vec4(push.zero);
  }
