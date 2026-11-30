package art.arcane.wormholes.portal;

import java.util.Locale;

public enum PortalArrivalMode
{
	PORTAL("Portal", false, false),
	PERSONAL("Personal", true, true),
	LAST_LOCATION("Last Location", true, false);

	private static final PortalArrivalMode[] CYCLE = values();
	private final String displayName;
	private final boolean lastLocation;
	private final boolean personalView;

	PortalArrivalMode(String displayName, boolean lastLocation, boolean personalView)
	{
		this.displayName = displayName;
		this.lastLocation = lastLocation;
		this.personalView = personalView;
	}

	public String displayName()
	{
		return displayName;
	}

	public boolean landsAtLastLocation()
	{
		return lastLocation;
	}

	public boolean showsLastLocation()
	{
		return personalView;
	}

	public PortalArrivalMode next()
	{
		return CYCLE[(ordinal() + 1) % CYCLE.length];
	}

	public static PortalArrivalMode parse(String name)
	{
		if(name == null)
		{
			return PORTAL;
		}
		try
		{
			return valueOf(name.trim().toUpperCase(Locale.ROOT));
		}
		catch(IllegalArgumentException e)
		{
			return PORTAL;
		}
	}
}
