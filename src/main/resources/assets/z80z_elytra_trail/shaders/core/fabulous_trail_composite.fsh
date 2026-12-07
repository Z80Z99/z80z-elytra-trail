#version 150

uniform sampler2D TrailColor, TrailDepth;
uniform sampler2D TranslucentColor, TranslucentDepth;
uniform sampler2D ItemEntityColor, ItemEntityDepth;
uniform sampler2D ParticlesColor, ParticlesDepth;
uniform sampler2D WeatherColor, WeatherDepth;
uniform sampler2D CloudsColor, CloudsDepth;

out vec4 fragColor;

vec4 frontColors[5];
float frontDepths[5];
int frontCount = 0;

void collectFront(sampler2D colors, sampler2D depths, ivec2 pixel, float trailZ) {
    float z = texelFetch(depths, pixel, 0).r;
    if (z >= trailZ) {
        return;
    }
    vec4 color = texelFetch(colors, pixel, 0);
    if (color.a <= 0.0) {
        return;
    }
    int i = frontCount++;
    while (i > 0) {
        if (frontDepths[i - 1] >= z) {
            break;
        }
        frontColors[i] = frontColors[i - 1];
        frontDepths[i] = frontDepths[i - 1];
        --i;
    }
    frontColors[i] = color;
    frontDepths[i] = z;
}

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 trail = texelFetch(TrailColor, pixel, 0);
    if (all(equal(trail, vec4(0.0)))) {
        discard;
    }

    float trailZ = texelFetch(TrailDepth, pixel, 0).r;
    collectFront(TranslucentColor, TranslucentDepth, pixel, trailZ);
    collectFront(ItemEntityColor, ItemEntityDepth, pixel, trailZ);
    collectFront(ParticlesColor, ParticlesDepth, pixel, trailZ);
    collectFront(WeatherColor, WeatherDepth, pixel, trailZ);
    collectFront(CloudsColor, CloudsDepth, pixel, trailZ);

    vec3 foreground = vec3(0.0);
    float transmission = 1.0;
    for (int i = 0; i < frontCount; ++i) {
        vec4 front = frontColors[i];
        foreground = front.rgb + foreground * (1.0 - front.a);
        transmission *= 1.0 - front.a;
    }
    // The resolved scene already contains the foreground. Retain its share when
    // blending the trail over the scene, and attenuate only the trail behind it.
    fragColor = vec4(trail.rgb * transmission + foreground * trail.a, trail.a);
}
