// NovaUltra 100X - user settings (exposed in the Iris shader settings screen)
// Values in brackets are the choices Iris shows in the UI.

#define SHADOW_MAP_RESOLUTION 2048 // [1024 2048 3072 4096 8192]
#define SHADOW_DISTANCE 160.0 // [64.0 96.0 128.0 160.0 224.0 320.0]
#define SHADOW_SOFTNESS 2 // [1 2 3 4]

#define VOLUMETRIC_CLOUDS 1 // [0 1]
#define CLOUD_QUALITY 2 // [1 2 3]
#define CLOUD_COVERAGE 0.52 // [0.34 0.44 0.52 0.62 0.72]
#define VOLUMETRIC_LIGHT 1 // [0 1]
#define VOLUMETRIC_QUALITY 2 // [1 2 3]
#define GODRAY_STRENGTH 1.0 // [0.0 0.5 1.0 1.5 2.0]
#define FOG_DENSITY 1.0 // [0.4 0.7 1.0 1.4 2.0]

#define SSAO 1 // [0 1]
#define SSR 1 // [0 1]
#define POM 1 // [0 1]
#define REFLECTION_STRENGTH 1.0 // [0.0 0.5 1.0 1.5]
#define RAIN_PUDDLES 1 // [0 1]
#define CAUSTICS 1 // [0 1]
#define DYNAMIC_LIGHTS 1 // [0 1]
#define EMISSIVE_STRENGTH 1.0 // [0.5 1.0 1.5 2.0]

#define WAVING_FOLIAGE 1 // [0 1]
#define WATER_WAVES 1 // [0 1]
#define WATER_QUALITY 2 // [1 2 3]

#define AURORA 1 // [0 1]
#define RAINBOW 1 // [0 1]
#define SHOOTING_STARS 1 // [0 1]

#define BLOOM 1 // [0 1]
#define BLOOM_STRENGTH 0.65 // [0.25 0.45 0.65 0.9 1.3]
#define DOF 0 // [0 1]
#define MOTION_BLUR 0 // [0 1]
#define FXAA 1 // [0 1]
#define LENS_FLARE 1 // [0 1]
#define FILM_GRAIN 0 // [0 1]
#define CHROMATIC_ABERRATION 1 // [0 1]
#define EXPOSURE 1.05 // [0.7 0.85 1.05 1.25 1.5]
#define SATURATION 1.12 // [0.8 0.95 1.12 1.3 1.5]

// Internal pipeline constants read by Iris/OptiFine.
const int shadowMapResolution = SHADOW_MAP_RESOLUTION;
const float shadowDistance = SHADOW_DISTANCE;
const float sunPathRotation = -28.0;
const int colortex0Format = RGBA16F;
const int colortex1Format = RGBA16F;
const int colortex2Format = RGBA8;
const int colortex3Format = RGBA16F;
const int colortex4Format = RGBA16F;
const int shadowcolor0Format = RGBA8;
