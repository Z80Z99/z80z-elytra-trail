#version 150

#moj_import <fog.glsl>

uniform sampler2D Sampler0;

uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

// 残影颜色；GhostDetail = 0 纯色剪影，1 保留贴图的明暗细节
uniform vec4 GhostTint;
uniform float GhostDetail;

in float vertexDistance;
in vec4 vertexColor;
in vec4 lightMapColor;
in vec4 overlayColor;
in vec2 texCoord0;
in vec4 normal;

out vec4 fragColor;

const vec3 LUMA = vec3(0.299, 0.587, 0.114);

void main() {
    vec4 texel = texture(Sampler0, texCoord0);
    if (texel.a < 0.1) {
        discard;
    }
    // 明暗来自原版顶点色里的受光面；细节画风再乘上贴图自身的亮度
    float shade = dot(vertexColor.rgb * ColorModulator.rgb, LUMA);
    if (GhostDetail > 0.5) {
        shade *= dot(texel.rgb, LUMA);
    }
    vec4 color = vec4(GhostTint.rgb * shade, texel.a * vertexColor.a * ColorModulator.a * GhostTint.a);
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);
    color *= lightMapColor;
    fragColor = linear_fog(color, vertexDistance, FogStart, FogEnd, FogColor);
}
