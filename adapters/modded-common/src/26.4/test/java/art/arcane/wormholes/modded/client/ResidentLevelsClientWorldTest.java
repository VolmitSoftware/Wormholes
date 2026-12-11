package art.arcane.wormholes.modded.client;

import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.network.client.TravelMessage;
import net.minecraft.client.multiplayer.ClientLevel;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class ResidentLevelsClientWorldTest extends MinecraftTestBase {
    private static final TravelMessage.TravelWorld OBSERVED_OVERWORLD = new TravelMessage.TravelWorld(
        ResidentTestFixtures.OVERWORLD.dimension(), ResidentTestFixtures.OVERWORLD.dimensionType(), 0L, false,
        ResidentTestFixtures.OVERWORLD.flat(), ResidentTestFixtures.OVERWORLD.seaLevel(), ResidentTestFixtures.OVERWORLD.minY(),
        ResidentTestFixtures.OVERWORLD.height());

    @Test
    public void aLevelLeftWithoutTheServerSeedIsReusedForTheReturnRoute() {
        ClientLevel current = ResidentTestFixtures.level(OBSERVED_OVERWORLD);
        try (ResidentLevelsOpenCloseTest.Scope scope = new ResidentLevelsOpenCloseTest.Scope(current)) {
            ResidentLevels residents = scope.residents();
            ClientLevel destination = residents.open(ResidentTestFixtures.open(3, ResidentTestFixtures.OVERWORLD, 300, 300));
            residents.crossing(current);
            scope.minecraft.level = destination;
            residents.crossing(null);
            residents.retire(current);
            ResidentTestFixtures.loaded(current, 1, 1);
            assertSame(current, residents.open(ResidentTestFixtures.open(3, ResidentTestFixtures.OVERWORLD, 1, 2)));
            assertEquals(1, scope.levels.constructed().size());
        }
    }
}
