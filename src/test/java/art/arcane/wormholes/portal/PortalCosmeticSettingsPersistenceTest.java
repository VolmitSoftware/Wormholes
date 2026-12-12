package art.arcane.wormholes.portal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.junit.jupiter.api.Test;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.wormholes.util.Cuboid;
import art.arcane.volmlib.util.json.JSONObject;

public final class PortalCosmeticSettingsPersistenceTest
{
	@Test
	public void saveJsonWritesCosmeticKeys() throws Exception
	{
		World world = world("overworld", -64, 320, 63);
		LocalPortal portal = portal(world);
		portal.setAmbientStyle(AmbientParticleStyle.OUTLINE);
		portal.setAmbientColor(0x123456);
		portal.setSurfaceSkin("minecraft:glass");
		portal.setRenderMode(ProjectionRenderMode.VENTICULAR);
		portal.setPublicLookLabel(true);

		JSONObject json = portal.toJSON();

		assertEquals("OUTLINE", json.getString("ambientStyle"));
		assertEquals(0x123456, json.getInt("ambientColor"));
		assertEquals("minecraft:glass", json.getString("surfaceSkin"));
		assertFalse(json.has("surfaceThickness"));
		assertEquals("VENTICULAR", json.getString("renderMode"));
		assertTrue(json.getBoolean("publicLookLabel"));

		LocalPortal reloaded = loadPortal(json, world);
		assertEquals(AmbientParticleStyle.OUTLINE, reloaded.getAmbientStyle());
		assertEquals(0x123456, reloaded.getAmbientColor());
		assertEquals("minecraft:glass", reloaded.getSurfaceSkin());
		assertTrue(reloaded.hasSurfaceSkin());
		assertEquals(ProjectionRenderMode.VENTICULAR, reloaded.getRenderMode());
		assertTrue(reloaded.isPublicLookLabel());
	}

	@Test
	public void coatingRoundTripsAndIsOnlyWrittenWhenSet() throws Exception
	{
		World world = world("overworld", -64, 320, 63);
		LocalPortal portal = portal(world);
		assertEquals(ApertureCoating.NONE, portal.getCoating());
		assertFalse(portal.toJSON().has("coating"));

		ApertureCoating coating = new ApertureCoating(0.4F, 0.65F, 0x204080);
		portal.setCoating(coating);
		JSONObject json = portal.toJSON();
		JSONObject stored = json.getJSONObject("coating");
		assertEquals(Set.of("opacity", "sheen", "color"), stored.keySet());
		assertEquals(0.4F, (float) stored.getDouble("opacity"));
		assertEquals(0.65F, (float) stored.getDouble("sheen"));
		assertEquals(0x204080, stored.getInt("color"));
		assertEquals(coating, loadPortal(json, world).getCoating());

		stored.put("opacity", 7.5D);
		stored.remove("sheen");
		assertEquals(new ApertureCoating(1.0F, 0.0F, 0x204080), loadPortal(json, world).getCoating());

		portal.setCoating(null);
		assertEquals(ApertureCoating.NONE, portal.getCoating());
		assertFalse(portal.toJSON().has("coating"));
	}

	@Test
	public void styleRoundTripsAndIsOnlyWrittenWhenSet() throws Exception
	{
		World world = world("overworld", -64, 320, 63);
		LocalPortal portal = portal(world);
		assertEquals(ViewStyle.NONE, portal.getStyle());
		assertFalse(portal.toJSON().has("style"));

		ViewStyle style = new ViewStyle(64, 48, ViewStyle.Filter.SMOOTH, 0.25F, 20.0F, true, 1.5F);
		portal.setStyle(style);
		JSONObject json = portal.toJSON();
		JSONObject stored = json.getJSONObject("style");
		assertEquals(Set.of("gridColumns", "gridRows", "filter", "frameRatio", "maxHz", "hold", "trailHalfLife"), stored.keySet());
		assertEquals("SMOOTH", stored.getString("filter"));
		assertEquals(style, loadPortal(json, world).getStyle());

		stored.put("gridColumns", 9000);
		stored.put("filter", "BLURRY");
		stored.remove("hold");
		assertEquals(new ViewStyle(ViewStyle.MAX_GRID, 48, ViewStyle.Filter.NEAREST, 0.25F, 20.0F, false, 1.5F), loadPortal(json, world).getStyle());

		portal.setStyle(ViewStyle.NONE.withFilter(ViewStyle.Filter.SMOOTH));
		assertTrue(portal.toJSON().has("style"));
		portal.setStyle(null);
		assertEquals(ViewStyle.NONE, portal.getStyle());
		assertFalse(portal.toJSON().has("style"));
	}

	@Test
	public void portalSavedWithoutStyleKeysLoadsUnstyledWithOtherSettingsUnchanged() throws Exception
	{
		World world = world("overworld", -64, 320, 63);
		LocalPortal portal = portal(world);
		portal.setCoating(new ApertureCoating(0.4F, 0.65F, 0x204080));
		portal.setRenderMode(ProjectionRenderMode.VENTICULAR);
		JSONObject json = portal.toJSON();
		assertFalse(json.has("style"));
		String before = json.toString();

		LocalPortal reloaded = loadPortal(json, world);

		assertEquals(ViewStyle.NONE, reloaded.getStyle());
		assertTrue(reloaded.getStyle().isNone());
		assertEquals(new ApertureCoating(0.4F, 0.65F, 0x204080), reloaded.getCoating());
		assertEquals(before, reloaded.toJSON().toString());
	}

	@Test
	public void portalSavedWithoutCoatingKeysLoadsUncoatedWithOtherSettingsUnchanged() throws Exception
	{
		World world = world("overworld", -64, 320, 63);
		LocalPortal portal = portal(world);
		portal.setAmbientStyle(AmbientParticleStyle.OUTLINE);
		portal.setAmbientColor(0x123456);
		portal.setSurfaceSkin("minecraft:glass");
		portal.setRenderMode(ProjectionRenderMode.VENTICULAR);
		JSONObject json = portal.toJSON();
		assertFalse(json.has("coating"));
		String before = json.toString();

		LocalPortal reloaded = loadPortal(json, world);

		assertEquals(ApertureCoating.NONE, reloaded.getCoating());
		assertTrue(reloaded.getCoating().isNone(false));
		assertEquals(AmbientParticleStyle.OUTLINE, reloaded.getAmbientStyle());
		assertEquals(0x123456, reloaded.getAmbientColor());
		assertEquals("minecraft:glass", reloaded.getSurfaceSkin());
		assertEquals(ProjectionRenderMode.VENTICULAR, reloaded.getRenderMode());
		assertEquals(before, reloaded.toJSON().toString());
	}

	@Test
	public void legacySurfaceThicknessKeyLoadsAndIsDroppedOnResave() throws Exception
	{
		World world = world("overworld", -64, 320, 63);
		LocalPortal portal = portal(world);
		portal.setSurfaceSkin("minecraft:glass");
		JSONObject json = portal.toJSON();
		json.put("surfaceThickness", 45);

		LocalPortal reloaded = loadPortal(json, world);

		assertEquals("minecraft:glass", reloaded.getSurfaceSkin());
		assertFalse(reloaded.toJSON().has("surfaceThickness"));
	}

	@Test
	public void loadJsonDefaultsMissingKeys() throws Exception
	{
		World world = world("overworld", -64, 320, 63);
		LocalPortal portal = portal(world);
		JSONObject json = portal.toJSON();
		json.remove("ambientStyle");
		json.remove("ambientColor");
		json.remove("surfaceSkin");
		json.remove("renderMode");
		json.remove("publicLookLabel");

		LocalPortal reloaded = loadPortal(json, world);

		assertEquals(AmbientParticleStyle.SPARKS, reloaded.getAmbientStyle());
		assertEquals(0xB969FF, reloaded.getAmbientColor());
		assertEquals("", reloaded.getSurfaceSkin());
		assertFalse(reloaded.hasSurfaceSkin());
		assertEquals(ProjectionRenderMode.VENTICULAR, reloaded.getRenderMode());
		assertFalse(reloaded.isPublicLookLabel());
	}

	@Test
	public void settersNormalizeColorAndSkin()
	{
		World world = world("overworld", -64, 320, 63);
		LocalPortal portal = portal(world);

		portal.setAmbientColor(-5);
		assertEquals(0, portal.getAmbientColor());

		portal.setAmbientColor(0x1000000);
		assertEquals(0xFFFFFF, portal.getAmbientColor());

		portal.setAmbientColor(0x00FF00);
		assertEquals(0x00FF00, portal.getAmbientColor());

		portal.setSurfaceSkin("  Minecraft:Glass  ");
		assertEquals("minecraft:glass", portal.getSurfaceSkin());
		assertTrue(portal.hasSurfaceSkin());

		portal.setSurfaceSkin("   ");
		assertEquals("", portal.getSurfaceSkin());
		assertFalse(portal.hasSurfaceSkin());
	}

	@Test
	public void onlyOpaqueSurfaceSkinsBlockProjection()
	{
		LocalPortal portal = portal(world("overworld", -64, 320, 63));

		portal.setSurfaceSkin("minecraft:glass");
		assertFalse(portal.blocksProjection());

		portal.setSurfaceSkin("minecraft:water");
		assertFalse(portal.blocksProjection());

		portal.setSurfaceSkin("minecraft:lava");
		assertTrue(portal.blocksProjection());

		portal.setSurfaceSkin("");
		assertFalse(portal.blocksProjection());
	}

	@Test
	public void ambientStyleSetterIgnoresNull()
	{
		World world = world("overworld", -64, 320, 63);
		LocalPortal portal = portal(world);
		portal.setAmbientStyle(AmbientParticleStyle.CORNERS);

		portal.setAmbientStyle(null);

		assertEquals(AmbientParticleStyle.CORNERS, portal.getAmbientStyle());
	}

	private static LocalPortal portal(World world)
	{
		PortalStructure structure = new PortalStructure();
		structure.setArea(cuboid());
		structure.setWorld(world);
		return new LocalPortal(UUID.randomUUID(), PortalType.WORMHOLE, structure);
	}

	private static LocalPortal loadPortal(JSONObject stored, World world) throws Exception
	{
		PortalStructure structure = new PortalStructure();
		structure.setArea(cuboid());
		structure.setWorld(world);
		LocalPortal portal = new LocalPortal(UUID.fromString(stored.getString("id")), PortalType.valueOf(stored.getString("type")), structure);
		return withBukkitWorld(world, () ->
		{
			portal.loadJSON(stored);
			return portal;
		});
	}

	private static <T> T withBukkitWorld(World world, Supplier<T> action) throws Exception
	{
		synchronized(Bukkit.class)
		{
			Field serverField = Bukkit.class.getDeclaredField("server");
			serverField.setAccessible(true);
			Object previous = serverField.get(null);
			serverField.set(null, server(world));
			try
			{
				return action.get();
			}
			finally
			{
				serverField.set(null, previous);
			}
		}
	}

	private static Server server(World world)
	{
		return (Server) Proxy.newProxyInstance(Server.class.getClassLoader(), new Class<?>[] { Server.class }, (proxy, method, arguments) -> switch(method.getName())
		{
			case "getWorlds" -> List.of(world);
			case "createBlockData" -> blockData((String) arguments[0]);
			case "getName" -> "PortalCosmeticSettingsTestServer";
			case "toString" -> "PortalCosmeticSettingsTestServer";
			case "hashCode" -> Integer.valueOf(System.identityHashCode(proxy));
			case "equals" -> Boolean.valueOf(proxy == arguments[0]);
			default -> throw new UnsupportedOperationException(method.getName());
		});
	}

	private static BlockData blockData(String state)
	{
		return (BlockData) Proxy.newProxyInstance(BlockData.class.getClassLoader(), new Class<?>[] { BlockData.class }, (proxy, method, arguments) -> switch(method.getName())
		{
			case "getAsString" -> state;
			case "toString" -> state;
			case "hashCode" -> Integer.valueOf(System.identityHashCode(proxy));
			case "equals" -> Boolean.valueOf(proxy == arguments[0]);
			default -> throw new UnsupportedOperationException(method.getName());
		});
	}

	private static Cuboid cuboid()
	{
		Map<String, Object> values = new HashMap<String, Object>();
		values.put("worldKey", "minecraft:overworld");
		values.put("x1", Integer.valueOf(0));
		values.put("y1", Integer.valueOf(64));
		values.put("z1", Integer.valueOf(0));
		values.put("x2", Integer.valueOf(0));
		values.put("y2", Integer.valueOf(66));
		values.put("z2", Integer.valueOf(2));
		return new Cuboid(values);
	}

	private static World world(String key, int minimumHeight, int maximumHeight, int seaLevel)
	{
		NamespacedKey namespacedKey = NamespacedKey.minecraft(key);
		return (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[] { World.class }, (proxy, method, arguments) -> switch(method.getName())
		{
			case "getName" -> key;
			case "getKey" -> namespacedKey;
			case "getUID" -> UUID.nameUUIDFromBytes(namespacedKey.toString().getBytes());
			case "getMinHeight" -> Integer.valueOf(minimumHeight);
			case "getMaxHeight" -> Integer.valueOf(maximumHeight);
			case "getSeaLevel" -> Integer.valueOf(seaLevel);
			case "toString" -> "PortalCosmeticSettingsTestWorld[" + namespacedKey + "]";
			case "hashCode" -> Integer.valueOf(System.identityHashCode(proxy));
			case "equals" -> Boolean.valueOf(proxy == arguments[0]);
			default -> throw new UnsupportedOperationException(method.getName());
		});
	}
}
