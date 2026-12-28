#version 450
#extension GL_ARB_separate_shader_objects : enable

layout(binding = 0) uniform sampler2D textureD;

layout(push_constant, std430) uniform UboPush {
  mat4  viewProject;
  float zero; // always 0, see NO_DIRECT_TEXEL_OUTPUT in materials/main.frag
  };

layout(location = 0) in  vec2 UV;
layout(location = 0) out vec4 outColor;

void main() {
  vec4 t = texture(textureD,UV);
  if(t.a<0.5)
    discard;
  outColor = t + vec4(zero);
  }
