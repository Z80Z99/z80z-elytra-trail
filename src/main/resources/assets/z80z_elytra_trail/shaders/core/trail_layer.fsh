#version 150

uniform vec4 ColorModulator;
uniform int Additive;
uniform float NearFadeRadius;

in vec4 vertexColor;
in vec3 relativePosition;
out vec4 fragColor;

void main() {
    vec4 color = vertexColor * ColorModulator;
    if (NearFadeRadius > 0.0) {
        // Use the interpolated position, not the closest point of a whole quad.
        color.a *= smoothstep(NearFadeRadius, 2.0 * NearFadeRadius, length(relativePosition));
    }
    if (color.a <= 0.0) {
        discard;
    }
    // Additive ribbons emit light without dimming the background.
    fragColor = vec4(color.rgb * color.a, Additive == 0 ? color.a : 0.0);
}
