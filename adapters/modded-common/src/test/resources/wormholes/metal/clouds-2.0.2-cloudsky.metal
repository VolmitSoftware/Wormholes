// The declaration of the cloud march in Metal Shaders 2.0.2 (mcopt/shade/clouds.metal, Apache License 2.0), as the mod ships it.
static CloudResult cloudSky(float3 dir, int steps, int lsteps, int q, float jitter, constant ShadeFrame &f, constant CloudParams &c,
                            texture2d<half> weather, texture3d<half> noise, texture2d<half> lut, sampler lutS, float foot,
                            bool allowAlto, float domeDtMax, thread float &fallbackDist) {
