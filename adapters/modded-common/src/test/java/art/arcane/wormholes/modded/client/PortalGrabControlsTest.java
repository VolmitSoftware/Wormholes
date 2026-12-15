package art.arcane.wormholes.modded.client;

import art.arcane.optics.math.Vec3d;
import art.arcane.optics.portal.PortalPose;
import art.arcane.optics.transform.Quaternion;
import art.arcane.optics.stream.ViewStreamCapability;
import art.arcane.optics.stream.ViewStreamLimits;
import art.arcane.optics.stream.ViewStreamMessage;
import art.arcane.wormholes.modded.MinecraftPortalTools;
import art.arcane.wormholes.modded.MinecraftTestBase;
import art.arcane.wormholes.modded.client.menu.ClientScreens;
import art.arcane.wormholes.network.client.ClientViewExtensions;
import art.arcane.wormholes.network.client.PortalGrabExtension;
import art.arcane.wormholes.network.client.PortalGrabExtension.Action;
import art.arcane.wormholes.network.client.PortalGrabExtension.Gesture;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class PortalGrabControlsTest extends MinecraftTestBase {
    private final ClientViewHarness harness = new ClientViewHarness(ViewStreamCapability.ALL);
    private final List<Gesture> sent = new ArrayList<>();
    private final Minecraft game = mock(Minecraft.class);
    private final WormholesClient client = mock(WormholesClient.class);
    private final LocalPlayer player = mock(LocalPlayer.class);
    private final ItemStack wand = mock(ItemStack.class);
    private final KeyMapping use = mock(KeyMapping.class);
    private final KeyMapping attack = mock(KeyMapping.class);
    private final List<MockedStatic<?>> mocks = new ArrayList<>();

    private <T> MockedStatic<T> install(Class<T> type) {
        MockedStatic<T> access = mockStatic(type);
        mocks.add(access);
        return access;
    }

    private static void field(Class<?> type, Object owner, String name, Object value) throws Exception {
        var field = type.getField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    @Before
    public void connect() throws Exception {
        Options options = mock(Options.class);
        field(Options.class, options, "keyUse", use);
        field(Options.class, options, "keyAttack", attack);
        field(Minecraft.class, game, "options", options);
        game.player = player;
        when(player.getMainHandItem()).thenReturn(wand);
        when(player.isShiftKeyDown()).thenReturn(true);
        when(client.session()).thenReturn(harness.session);
        doAnswer(call -> {
            ViewStreamMessage.Extension extension = call.getArgument(0);
            sent.add((Gesture) extension.payload());
            return null;
        }).when(client).send(any());
        install(Minecraft.class).when(Minecraft::getInstance).thenReturn(game);
        install(WormholesClient.class).when(WormholesClient::instance).thenReturn(client);
        install(MinecraftPortalTools.class).when(() -> MinecraftPortalTools.isWand(wand)).thenReturn(true);
        install(ClientScreens.class);
    }

    @After
    public void disconnect() {
        for (var access : mocks) access.close();
    }

    private void reply(Action action) throws Exception {
        harness.receive(PortalGrabExtension.INSTANCE.wrap(new Gesture(action, 0)), ViewStreamLimits.FLAG_LAST);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, ClientViewHarness.EYE_Z);
    }

    @Test
    public void holdingUseThroughTheServerReplyDoesNotReleaseOrGrabTwice() throws Exception {
        when(use.isDown()).thenReturn(true);
        assertTrue(PortalGrabInput.use());
        assertFalse(PortalGrabInput.scroll(0, 1));
        reply(Action.HELD);
        for (int tick = 0; tick < 10; tick++) {
            PortalGrabInput.tick();
            assertTrue(PortalGrabInput.use());
        }
        assertEquals(List.of(new Gesture(Action.GRAB_FREE, 0)), sent);
        when(use.isDown()).thenReturn(false);
        PortalGrabInput.tick();
        when(player.isShiftKeyDown()).thenReturn(false);
        assertTrue(PortalGrabInput.use());
        reply(Action.IDLE);
        assertFalse(PortalGrabInput.scroll(0, 1));
        assertEquals(List.of(new Gesture(Action.GRAB_FREE, 0), new Gesture(Action.RELEASE_FREE, 0)), sent);
    }

    @Test
    public void sneakingAtReleaseLocksTheGridChoiceOnAnOlderSnapServer() {
        var old = new ClientViewHarness(ViewStreamCapability.ALL & ~ClientViewExtensions.PORTAL_GRAB_CONTROLS);
        when(client.session()).thenReturn(old.session);
        old.session.grab.held(true);
        tapShift();
        assertTrue(PortalGrabInput.use());
        when(player.isShiftKeyDown()).thenReturn(false);
        assertEquals(List.of(new Gesture(Action.RELEASE_SNAPPED, 0)), sent);
    }

    private void tapShift() {
        PortalGrabInput.shift(InputConstants.KEY_LSHIFT, InputConstants.PRESS);
        PortalGrabInput.shift(InputConstants.KEY_LSHIFT, InputConstants.RELEASE);
    }

    @Test
    public void tapAndDoubleTapAreIndependentOfSneakingAtRelease() throws Exception {
        tapShift();
        reply(Action.HELD);
        PortalGrabInput.shift(InputConstants.KEY_LSHIFT, InputConstants.RELEASE);
        tapShift();
        reply(Action.HELD);
        tapShift();
        tapShift();
        tapShift();
        assertTrue(PortalGrabInput.use());
        assertEquals(List.of(new Gesture(Action.SNAP, 0), new Gesture(Action.LOCK_SNAP, 0),
            new Gesture(Action.UNLOCK_SNAP, 0), new Gesture(Action.RELEASE_FREE, 0)), sent);
    }

    @Test
    public void wheelChordsConsumeShiftEvenOnHorizontalTrackpads() throws Exception {
        reply(Action.HELD);
        when(game.hasShiftDown()).thenReturn(true);
        PortalGrabInput.shift(InputConstants.KEY_RSHIFT, InputConstants.PRESS);
        assertTrue(PortalGrabInput.scroll(1, 0));
        when(game.hasAltDown()).thenReturn(true);
        assertTrue(PortalGrabInput.scroll(0, -2));
        PortalGrabInput.shift(InputConstants.KEY_RSHIFT, InputConstants.RELEASE);
        when(game.hasAltDown()).thenReturn(false);
        when(game.hasShiftDown()).thenReturn(false);
        when(game.hasControlDown()).thenReturn(true);
        assertTrue(PortalGrabInput.scroll(0, 2));
        assertEquals(List.of(new Gesture(Action.ROLL, 1), new Gesture(Action.PITCH, -2), new Gesture(Action.SIZE, 2)), sent);
    }

    @Test
    public void outlinesAreLocalToTheActiveGripAndInterruptedTapsDoNotLeak() throws Exception {
        var pose = new PortalPose(Vec3d.ZERO, Quaternion.IDENTITY, 2, 3);
        var frame = PortalGrabExtension.INSTANCE.wrap(new Gesture(Action.OUTLINE, 0, pose));
        reply(Action.HELD);
        harness.receive(frame, ViewStreamLimits.FLAG_LAST);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, ClientViewHarness.EYE_Z);
        assertTrue(PortalGrabInput.showOutline());
        PortalGrabInput.shift(InputConstants.KEY_LSHIFT, InputConstants.PRESS);
        when(ClientScreens.current()).thenReturn(mock(Screen.class));
        PortalGrabInput.tick();
        assertFalse(PortalGrabInput.showOutline());
        when(ClientScreens.current()).thenReturn(null);
        PortalGrabInput.shift(InputConstants.KEY_LSHIFT, InputConstants.RELEASE);
        assertTrue(sent.isEmpty());
        reply(Action.IDLE);
        harness.receive(frame, ViewStreamLimits.FLAG_LAST);
        harness.tick(ClientViewHarness.EYE_X, ClientViewHarness.EYE_Y, ClientViewHarness.EYE_Z);
        assertFalse(PortalGrabInput.showOutline());
        reply(Action.HELD);
        assertFalse(PortalGrabInput.showOutline());
        harness.session.clearPortals();
        assertFalse(PortalGrabInput.showOutline());
    }

    @Test
    public void releaseFallsBackToOriginalWireActionWithAnOlderServer() {
        var old = new ClientViewHarness(ViewStreamCapability.ALL & ~ClientViewExtensions.PORTAL_GRAB_SNAP);
        when(client.session()).thenReturn(old.session);
        old.session.grab.held(true);
        assertTrue(PortalGrabInput.use());
        assertEquals(List.of(new Gesture(Action.RELEASE, 0)), sent);
    }

    @Test
    public void cancelConsumesTheRestOfTheAttackEvenAfterIdle() throws Exception {
        reply(Action.HELD);
        when(attack.isDown()).thenReturn(true);
        assertTrue(PortalGrabInput.attack(false));
        assertTrue(PortalGrabInput.attack(true));
        reply(Action.IDLE);
        PortalGrabInput.tick();
        assertTrue(PortalGrabInput.attack(true));
        assertTrue(PortalGrabInput.attack(false));
        assertEquals(List.of(new Gesture(Action.CANCEL, 0)), sent);
        when(attack.isDown()).thenReturn(false);
        PortalGrabInput.tick();
        assertFalse(PortalGrabInput.attack(false));
    }

    @Test
    public void ordinaryClicksAndHotbarScrollingAreNotCaptured() {
        when(player.isShiftKeyDown()).thenReturn(false);
        assertFalse(PortalGrabInput.use());
        assertFalse(PortalGrabInput.attack(true));
        assertFalse(PortalGrabInput.scroll(0, 1));
        when(player.isShiftKeyDown()).thenReturn(true);
        when(player.getMainHandItem()).thenReturn(ItemStack.EMPTY);
        assertFalse(PortalGrabInput.use());
        when(player.getMainHandItem()).thenReturn(wand);
        var legacy = new ClientViewHarness(ViewStreamCapability.ALL & ~ClientViewExtensions.PORTAL_GRAB);
        when(client.session()).thenReturn(legacy.session);
        assertFalse(PortalGrabInput.use());
        assertTrue(sent.isEmpty());
    }

    @Test
    public void scrollIsIgnoredInMenusAndLosesItsFractionAfterSessionReset() throws Exception {
        reply(Action.HELD);
        when(ClientScreens.current()).thenReturn(mock(Screen.class));
        assertFalse(PortalGrabInput.scroll(0, 2));
        assertFalse(PortalGrabInput.use());
        when(ClientScreens.current()).thenReturn(null);
        assertFalse(PortalGrabInput.scroll(0, Double.NaN));
        assertFalse(PortalGrabInput.scroll(0, Double.POSITIVE_INFINITY));
        assertTrue(PortalGrabInput.scroll(0, .9));
        harness.session.clearPortals();
        assertFalse(PortalGrabInput.scroll(0, 1));
        reply(Action.HELD);
        assertTrue(PortalGrabInput.scroll(0, .25));
        assertTrue(sent.isEmpty());
        assertTrue(PortalGrabInput.scroll(0, .75));
        assertEquals(List.of(new Gesture(Action.DISTANCE, 1)), sent);
    }
}
