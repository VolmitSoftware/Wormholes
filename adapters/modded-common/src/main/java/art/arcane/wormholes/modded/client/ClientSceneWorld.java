package art.arcane.wormholes.modded.client;

import art.arcane.optics.entity.EntitySnapshot;
import art.arcane.optics.entity.EntityAnimation;
import art.arcane.wormholes.portal.effects.PortalAnimation;
import art.arcane.optics.fidelity.AcousticsProfile;

import java.util.UUID;

public interface ClientSceneWorld {
    boolean spawn(int entityId, UUID projectionId, EntitySnapshot visual);

    void move(int entityId, EntitySnapshot visual, EntitySnapshot previous);

    void tick(int entityId, int portalKey, boolean nativeMesh);

    default void event(int entityId, EntityAnimation event) {
    }

    void metadata(int entityId, byte[] metadata);

    void equipment(int entityId, byte[] equipment);

    void remove(int entityId, EntitySnapshot visual);

    void particle(String key, double x, double y, double z, double spread, double speed, int count);

    void weatherParticle(String key, double x, double y, double z, double spread);

    void burst(String key, double x, double y, double z, double spreadHorizontal, double spreadVertical, double speed, int count);

    void emission(PortalAnimation.ParticleEmission emission);

    void dust(double x, double y, double z, int rgb, float scale);

    void sound(String key, double x, double y, double z, float volume, float pitch, AcousticsProfile.SoundClass soundClass);

    float rain();

    float thunder();

    void weather(float rain, float thunder);

    boolean hasClock();

    long clock();

    void clock(long ticks);

    long gameTime();
}
