package art.arcane.wormholes.portal;

import java.util.Locale;
import java.util.function.Predicate;


public final class PortalSurfaceSkins
{
	private PortalSurfaceSkins()
	{
	}

	public static String normalizeSkin(String skin)
	{
		if(skin == null)
		{
			return "";
		}

		String trimmed = skin.trim();
		if(trimmed.isEmpty())
		{
			return "";
		}

		return trimmed.toLowerCase(Locale.ROOT);
	}

	public static boolean isFluid(String skin)
	{
		String id = baseId(normalizeSkin(skin));
		return id.equals("water") || id.equals("lava");
	}

	public static boolean isTransparentSkin(String skin, Predicate<String> nonOccludingBlock)
	{
		String normalized = normalizeSkin(skin);
		if(normalized.isEmpty())
		{
			return false;
		}

		String id = baseId(normalized);
		if(id.equals("lava"))
		{
			return false;
		}
		if(id.equals("water")
				|| id.contains("glass")
				|| id.endsWith("ice")
				|| id.contains("slime_block")
				|| id.contains("honey_block")
				|| id.contains("barrier"))
		{
			return true;
		}

		return nonOccludingBlock.test(id);
	}

	private static String baseId(String normalized)
	{
		int bracket = normalized.indexOf('[');
		String withoutProperties = bracket >= 0 ? normalized.substring(0, bracket) : normalized;
		int colon = withoutProperties.indexOf(':');
		return colon >= 0 ? withoutProperties.substring(colon + 1) : withoutProperties;
	}

}
