package art.arcane.wormholes.modded.client.world;

/** Another level's fog in place of the live one, until it closes. */
@FunctionalInterface
public interface FogScope extends AutoCloseable {
    @Override
    void close();
}
