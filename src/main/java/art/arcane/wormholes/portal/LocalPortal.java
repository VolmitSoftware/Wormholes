package art.arcane.wormholes.portal;

import art.arcane.optics.aperture.ApertureCoating;
import art.arcane.optics.render.ViewStyle;
import art.arcane.wormholes.network.PortalSettingsTarget;
import art.arcane.optics.math.Vec3d;
import java.util.Map;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CompletableFuture;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import art.arcane.wormholes.Wormholes;
import art.arcane.wormholes.hook.PortalExtension;
import art.arcane.wormholes.localization.WormholesMessages;
import art.arcane.wormholes.menu.MenuScope;
import art.arcane.wormholes.menu.MenuService;
import art.arcane.wormholes.menu.portal.PortalRoutes;
import art.arcane.wormholes.util.BukkitGeometry;
import art.arcane.wormholes.portal.rtp.RtpSettings;
import art.arcane.optics.math.Box;
import art.arcane.optics.math.Face;
import art.arcane.wormholes.api.traversal.internal.TraversalCostGateway;
import art.arcane.wormholes.util.F;
import art.arcane.volmlib.util.json.JSONObject;
import art.arcane.optics.frame.Frame;
import art.arcane.optics.frame.QuarterTurn;
import art.arcane.optics.shape.ShapeDescriptor;

public class LocalPortal extends Portal implements ILocalPortal, Listener, PortalSettingsTarget
{
	private final LocalPortalLinking linking = new LocalPortalLinking(this);
	private final LocalPortalSettings settings = new LocalPortalSettings(this);
	private final LocalPortalGate gate = new LocalPortalGate(this);
	private final LocalPortalPersistence persistence = new LocalPortalPersistence(this);
	private final LocalPortalEffects effects = new LocalPortalEffects(this);
	private final LocalPortalTraversal traversal = new LocalPortalTraversal(this);
	private final LocalPortalRtp rtp = new LocalPortalRtp(this);
	private final LocalPortalDepartureHold departureHold = new LocalPortalDepartureHold(this);
	private final LocalPortalPrompts prompts = new LocalPortalPrompts(this);
	private final LocalPortalText text = new LocalPortalText(this);
	private final LocalPortalAccess access = new LocalPortalAccess(this);
	private final PortalExtensions extensions = new PortalExtensions(this);
	private PortalStructure structure;
	private volatile PortalType type;
	private UUID owner;

	public LocalPortal(UUID id, PortalType type, PortalStructure structure)
	{
		super(id, BukkitGeometry.vector(structure.getCenter()));
		this.owner = id;
		this.type = type;
		this.structure = structure;
		gate.assignOpen(false);
		setName(F.capitalize(getType().name().toLowerCase()) + " " + id.toString().substring(0, 4));
		persistence.markClean();
		rtp.initializeDefaults(type);
		gate.rebuildView();
	}

    @Override
    public Vec3d getOrigin() {
        return structure.getApertureCenter();
    }

	LocalPortalSettings settings()
	{
		return settings;
	}

	LocalPortalGate gate()
	{
		return gate;
	}

	LocalPortalEffects effects()
	{
		return effects;
	}

	LocalPortalTraversal traversal()
	{
		return traversal;
	}

	LocalPortalRtp rtp()
	{
		return rtp;
	}

	LocalPortalDepartureHold departureHold()
	{
		return departureHold;
	}

	LocalPortalLinking linking()
	{
		return linking;
	}

	LocalPortalText text()
	{
		return text;
	}

	LocalPortalAccess access()
	{
		return access;
	}

	/** Lane-owned per-portal state. Null when the extension type is not registered. */
	public <T extends PortalExtension> T extension(Class<T> type)
	{
		return extensions.get(type);
	}

	public PortalExtensions extensions()
	{
		return extensions;
	}

	@Override
	public void saveJSON(JSONObject j)
	{
		persistence.writeState(j);
	}

	@Override
	public void loadJSON(JSONObject j)
	{
		persistence.readState(j);
	}

	@Override
	public JSONObject toJSON()
	{
		JSONObject o = new JSONObject();
		saveJSON(o);

		return o;
	}

	@Override
	public PortalStructure getStructure()
	{
		return structure;
	}

	void assignStructure(PortalStructure structure)
	{
		this.structure = structure;
	}

	@Override
	protected void applyFrame(Frame frame)
	{
		super.applyFrame(frame);
		PortalStructure current = structure;
		if(current != null)
		{
			current.orient(frame);
		}
	}

	@Override
	public PortalType getType()
	{
		return type;
	}

	void assignType(PortalType type)
	{
		this.type = type;
	}

	@Override
	public void setType(PortalType type)
	{
		linking.setType(type);
	}

	public RtpSettings getRtpSettings()
	{
		return rtp.getRtpSettings();
	}

	public void setRtpSettings(RtpSettings settings)
	{
		rtp.setRtpSettings(settings);
	}

	public long getRtpRevision()
	{
		return rtp.revision();
	}

	public void applyRtpSettings(RtpSettings settings)
	{
		rtp.applyRtpSettings(settings);
	}

	public RtpSettings defaultRtpSettings()
	{
		return rtp.defaultRtpSettings();
	}

	public World resolveRtpWorld(String worldKey)
	{
		return rtp.resolveRtpWorld(worldKey);
	}

	public boolean runRtpSourceTask(Runnable task)
	{
		return rtp.runSourceTask(task);
	}

	public PortalTravelCost getTravelCost()
	{
		return settings.getTravelCost();
	}

	public void setVanillaTravelCostItem(ItemStack item)
	{
		settings.setVanillaTravelCostItem(item);
	}

	public void setVanillaTravelCostQuantity(int quantity)
	{
		settings.setVanillaTravelCostQuantity(quantity);
	}

	public void setVaultTravelCost(String amount)
	{
		settings.setVaultTravelCost(amount);
	}

	public void clearTravelCost()
	{
		settings.clearTravelCost();
	}

	@Override
	public void update()
	{
		traversal.update();
	}

	@Override
	public void close()
	{
		gate.setOpen(false);
	}

	@Override
	public boolean isOpen()
	{
		return gate.isOpen();
	}

	@Override
	public void open()
	{
		gate.setOpen(true);
	}

	@Override
	public boolean isAmbientAttended()
	{
		return gate.isAmbientAttended();
	}

	@Override
	public void setAmbientAttended(boolean attended)
	{
		gate.setAmbientAttended(attended);
	}

	@Override
	public void setOpen(boolean open)
	{
		gate.setOpen(open);
	}

	public void playEffect(PortalEffect effect, Location location)
	{
		effects.playEffect(effect, location);
	}

	public void playEffect(PortalEffect effect)
	{
		playEffect(effect, null);
	}

	public void showProgress(String text)
	{
		prompts.showProgress(text);
	}

	public void hideProgress()
	{
		prompts.hideProgress();
	}

	public boolean isShowingProgress()
	{
		return prompts.isShowingProgress();
	}

	public String getCurrentProgress()
	{
		return prompts.getCurrentProgress();
	}

	@Override
	public void onLooking(Player p, boolean holdingWand)
	{
		prompts.onLooking(p, holdingWand);
	}

	@Override
	public void onWanded(Player p)
	{
		Wormholes.openMenu(p.getUniqueId(), PortalRoutes.home(getId()));
	}

	@Override
	public boolean isLookingAt(Player p)
	{
		return prompts.isLookingAt(p);
	}

	@Override
	public void setDirection(Face d)
	{
		gate.setDirection(d);
	}

	@Override
	public void setFrame(Frame frame)
	{
		gate.setFrame(frame);
	}

	@Override
	public void receive(Traversive t)
	{
		traversal.receive(t);
	}

	void receive(Traversive t, PortalTravelCost.Reservation reservation)
	{
		traversal.receive(t, reservation);
	}

	void receive(
			Traversive t,
			PortalTravelCost.Reservation reservation,
			TraversalCostGateway.Admission traversalAdmission)
	{
		traversal.receive(t, reservation, traversalAdmission);
	}

	@Override
	public Location computeExitTarget(Traversive t)
	{
		return traversal.computeExitTarget(t);
	}

	@Override
	public void completeRemoteArrival(Entity entity, Traversive t)
	{
		traversal.completeRemoteArrival(entity, t);
	}

	@Override
	public boolean canCompleteDeparture(Entity entity, Traversive traversive)
	{
		return traversal.canCompleteDeparture(entity, traversive);
	}

	@Override
	public CompletionStage<Boolean> prepareDeparture(Entity entity, Traversive traversive)
	{
		return departureHold.prepareDeparture(entity, traversive);
	}

	public boolean commitDepartureHold(Entity entity, Traversive traversive)
	{
		return departureHold.commitDeparture(entity, traversive);
	}

	public boolean bindDepartureClaim(Entity entity, Traversive traversive)
	{
		return LocalPortalTransitRegistry.bindDepartureClaim(entity, traversive);
	}

	public CompletionStage<Boolean> releaseDepartureClaim(Entity entity, Traversive traversive)
	{
		LocalPortalTransitRegistry.TeleportClaim claim = LocalPortalTransitRegistry.departureClaim(entity, traversive);
		return LocalPortalTransitRegistry.pendingTeleport(entity).thenApply(ignored ->
			LocalPortalTransitRegistry.clearTeleportInFlight(entity.getUniqueId(), claim));
	}

	public CompletableFuture<Void> beginDepartureTeleport(Entity entity)
	{
		return LocalPortalTransitRegistry.beginTeleport(entity);
	}

	public CompletionStage<Boolean> cancelDepartureHold(Entity entity, Traversive traversive)
	{
		return departureHold.cancelDepartureHold(entity, traversive);
	}

	@Override
	public boolean confirmDeparture(Entity entity, Traversive t)
	{
		if(!departureHold.commitDeparture(entity, t))
		{
			return false;
		}
		traversal.confirmDeparture(entity, t);
		return true;
	}

	@Override
	public void rejectDeparture(Entity entity, Traversive t)
	{
		departureHold.rejectDeparture(entity, t);
	}

	@Override
	public void rejectRemoteArrival(Entity entity, Traversive t)
	{
		traversal.rejectRemoteArrival(entity, t);
	}

	@Override
	public boolean canDepart(Entity entity)
	{
		return gate.canDepart(entity);
	}

	@Override
	public boolean canArrive(Entity entity)
	{
		return gate.canArrive(entity);
	}

	public boolean beginRtpTraversal(Entity entity, long nowMillis)
	{
		return rtp.beginTraversal(entity, nowMillis);
	}

	public boolean canContinueRtpTraversal(Entity entity)
	{
		return rtp.canContinueTraversal(entity);
	}

	public void cancelRtpTraversal(Entity entity)
	{
		rtp.cancelTraversal(entity);
	}

	public void rejectRtpCost(Entity entity, Traversive traversive, PortalTravelCost cost, PortalTravelCost.Status status)
	{
		traversal.rejectCostTraversal(entity, traversive, cost, status);
	}

	public void completeRtpTraversal(Entity entity, Traversive traversive, Frame targetFrame, Location target)
	{
		rtp.completeTraversal(entity, traversive, targetFrame, target);
	}

	public void startPlayerDepartureHold(Player player, Traversive traversive, long deadlineMillis, Runnable onCancel)
	{
		departureHold.startPlayerDepartureHold(player, traversive, deadlineMillis, onCancel);
	}

	public void startRtpTraversalHold(Entity entity, Traversive traversive, Runnable onCancel)
	{
		departureHold.startRtpTraversalHold(entity, traversive, onCancel);
	}

	static boolean isTeleportCoolingDown(UUID entityId, long now)
	{
		return LocalPortalTransitRegistry.isTeleportCoolingDown(entityId, now);
	}

	static void markTeleportCooldown(UUID entityId, long now)
	{
		LocalPortalTransitRegistry.markTeleportCooldown(entityId, now);
	}

	public static boolean clearTeleportCooldown(UUID entityId)
	{
		return LocalPortalTransitRegistry.clearTeleportCooldown(entityId);
	}

	public static void markRefusedBounce(UUID entityId, UUID portalId)
	{
		LocalPortalTransitRegistry.markRefusedBounce(entityId, portalId);
	}

	static boolean markTeleportInFlight(UUID entityId, long now)
	{
		return LocalPortalTransitRegistry.markTeleportInFlight(entityId, now);
	}

	public static boolean isTeleportInFlight(UUID entityId, long now)
	{
		return LocalPortalTransitRegistry.isTeleportInFlight(entityId, now);
	}

	public static boolean clearTeleportInFlight(UUID entityId)
	{
		return LocalPortalTransitRegistry.clearTeleportInFlight(entityId);
	}

	public static void latchReentry(UUID entityId, UUID portalId)
	{
		LocalPortalTransitRegistry.latchReentry(entityId, portalId);
	}

	public static boolean isReentryLatched(UUID entityId)
	{
		return LocalPortalTransitRegistry.isReentryLatched(entityId);
	}

	public static void clearReentryLatch(UUID entityId)
	{
		LocalPortalTransitRegistry.clearReentryLatch(entityId);
	}

	public static void latchReentryIfInsidePortal(Entity entity)
	{
		LocalPortalTransitRegistry.latchReentryIfInsidePortal(entity);
	}

	@Override
	public ITunnel getTunnel()
	{
		return linking.getTunnel();
	}

	@Override
	public boolean setDestination(IPortal portal)
	{
		return linking.setDestination(portal);
	}

	@Override
	public boolean linkRemote(String serverName, UUID portalId)
	{
		return linking.linkRemote(serverName, portalId);
	}

	@Override
	public void destroy()
	{
		if(!linking.destroy())
		{
			return;
		}
		extensions.onPortalDestroyed();
		linking.releaseTunnel();
	}

	public void retireForBulkDeletion()
	{
		if(!linking.retireForBulkDeletion())
		{
			return;
		}
		extensions.onPortalDestroyed();
	}

	@Override
	public boolean isDestroyed()
	{
		return linking.isDestroyed();
	}

	@Override
	public boolean hasTunnel()
	{
		return linking.hasTunnel();
	}

	@Override
	public void unlink()
	{
		linking.unlink();
	}

	@Override
	public UUID getDimensionalCounterpartId()
	{
		return linking.getDimensionalCounterpartId();
	}

	@Override
	public void setDimensionalCounterpartId(UUID counterpartId)
	{
		linking.setDimensionalCounterpartId(counterpartId);
	}

	@Override
	public DimensionalPortalKind getDimensionalPortalKind()
	{
		return linking.getDimensionalPortalKind();
	}

	@Override
	public void setDimensionalPortalKind(DimensionalPortalKind kind)
	{
		linking.setDimensionalPortalKind(kind);
	}

	public PortalTravelMode getTravelMode()
	{
		return settings.getTravelMode();
	}

	public void setTravelMode(PortalTravelMode mode)
	{
		settings.setTravelMode(mode);
	}

	public NetworkViewQuality getNetworkViewQuality()
	{
		return settings.getNetworkViewQuality();
	}

	public void setNetworkViewQuality(NetworkViewQuality quality)
	{
		settings.setNetworkViewQuality(quality);
	}

	public boolean canManage(UUID playerId, boolean administrator)
	{
		return access.canManage(playerId, administrator);
	}

	@Override
	public void uiChangeDirection(Player p)
	{
		prompts.uiChangeDirection(p);
	}

	public void invalidateMenus()
	{
		MenuService menus = Wormholes.menus;
		if(menus != null)
		{
			menus.invalidate(new MenuScope.Portal(getId()));
		}
	}

	public boolean applySurfaceSkinFromInteraction(Player player, String skin)
	{
		if(!access().ensureCanEditSurfaceSkin(player))
		{
			return false;
		}
		String previous = getSurfaceSkin();
		setSurfaceSkin(skin);
		String current = getSurfaceSkin();
		if(!previous.equals(current))
		{
			text().notifySetting(player, WormholesMessages.PORTAL_NETWORK_VALUE_CHANGED,
					LocalPortalText.arguments("label", LocalPortalText.localized(WormholesMessages.PORTAL_NETWORK_LABEL_SURFACE_SKIN),
							"value", current.isEmpty() ? LocalPortalText.localized(WormholesMessages.PORTAL_LABEL_SKIN_NONE) : current));
		}
		return true;
	}

	@EventHandler
	public void on(PlayerInteractEvent e)
	{
		prompts.handleInteract(e);
	}

	@Override
	public String getRouter(boolean dark)
	{
		return getRouter(dark, null);
	}

	@Override
	public String getRouter(boolean dark, IPortal source)
	{
		return text.router(dark, source);
	}

	@Override
	public boolean isGateway()
	{
		return getType().equals(PortalType.GATEWAY);
	}

	@Override
	public boolean supportsProjections()
	{
		return true;
	}

	@Override
	public boolean isProjecting()
	{
		return settings.isProjecting();
	}

	@Override
	public ProjectionMode getProjectionMode()
	{
		return settings.getProjectionMode();
	}

	@Override
	public void setProjectionMode(ProjectionMode mode)
	{
		settings.setProjectionMode(mode);
	}

	@Override
	public boolean isMirrorMode()
	{
		return settings.isMirrorMode();
	}

	@Override
	public void setMirrorMode(boolean mirrorMode)
	{
		settings.setMirrorMode(mirrorMode);
	}

	@Override
	public QuarterTurn getMirrorRotation()
	{
		return settings.getMirrorRotation();
	}

	@Override
	public void setMirrorRotation(QuarterTurn rotation)
	{
		settings.setMirrorRotation(rotation);
	}

	@Override
	public PortalPermissionMode getPermissionMode()
	{
		return settings.getPermissionMode();
	}

	@Override
	public void setPermissionMode(PortalPermissionMode mode)
	{
		settings.setPermissionMode(mode);
	}

	@Override
	public String getPermissionNode()
	{
		return settings.getPermissionNode();
	}

	@Override
	public boolean isOutgoingTraversalsEnabled()
	{
		return settings.isOutgoingTraversalsEnabled();
	}

	@Override
	public void setOutgoingTraversalsEnabled(boolean enabled)
	{
		settings.setOutgoingTraversalsEnabled(enabled);
	}

	@Override
	public boolean isIncomingTraversalsEnabled()
	{
		return settings.isIncomingTraversalsEnabled();
	}

	@Override
	public void setIncomingTraversalsEnabled(boolean enabled)
	{
		settings.setIncomingTraversalsEnabled(enabled);
	}

	@Override
	public int getNetworkViewDepth()
	{
		return settings.getNetworkViewDepth();
	}

	@Override
	public void setNetworkViewDepth(int depth)
	{
		settings.setNetworkViewDepth(depth);
	}

	@Override
	public int getNetworkViewLateralPad()
	{
		return settings.getNetworkViewLateralPad();
	}

	@Override
	public void setNetworkViewLateralPad(int lateralPad)
	{
		settings.setNetworkViewLateralPad(lateralPad);
	}

	@Override
	public int getNetworkViewHeartbeatTicks()
	{
		return settings.getNetworkViewHeartbeatTicks();
	}

	@Override
	public void setNetworkViewHeartbeatTicks(int ticks)
	{
		settings.setNetworkViewHeartbeatTicks(ticks);
	}

	@Override
	public int getNetworkViewEntityIntervalTicks()
	{
		return settings.getNetworkViewEntityIntervalTicks();
	}

	@Override
	public void setNetworkViewEntityIntervalTicks(int ticks)
	{
		settings.setNetworkViewEntityIntervalTicks(ticks);
	}

	@Override
	public int getNetworkViewUnsubscribeGraceSeconds()
	{
		return settings.getNetworkViewUnsubscribeGraceSeconds();
	}

	@Override
	public void setNetworkViewUnsubscribeGraceSeconds(int seconds)
	{
		settings.setNetworkViewUnsubscribeGraceSeconds(seconds);
	}

	@Override
	public String getNetworkViewFallbackBlock()
	{
		return settings.getNetworkViewFallbackBlock();
	}

	@Override
	public void setNetworkViewFallbackBlock(String blockState)
	{
		settings.setNetworkViewFallbackBlock(blockState);
	}

	@Override
	public boolean isBlackoutBackground()
	{
		return settings.isBlackoutBackground();
	}

	@Override
	public void setBlackoutBackground(boolean enabled)
	{
		settings.setBlackoutBackground(enabled);
	}

	@Override
	public BlackoutColor getBlackoutColor()
	{
		return settings.getBlackoutColor();
	}

	@Override
	public void setBlackoutColor(BlackoutColor color)
	{
		settings.setBlackoutColor(color);
	}

	@Override
	public int getActivationRange()
	{
		return settings.getActivationRange();
	}

	@Override
	public void setActivationRange(int rangeBlocks)
	{
		settings.setActivationRange(rangeBlocks);
	}

	@Override
	public double getEffectiveActivationRange()
	{
		return settings.getEffectiveActivationRange();
	}

	@Override
	public ProjectionRenderMode getRenderMode()
	{
		return settings.getRenderMode();
	}

	@Override
	public void setRenderMode(ProjectionRenderMode mode)
	{
		settings.setRenderMode(mode);
	}

	@Override
	public AmbientParticleStyle getAmbientStyle()
	{
		return settings.getAmbientStyle();
	}

	@Override
	public void setAmbientStyle(AmbientParticleStyle style)
	{
		settings.setAmbientStyle(style);
	}

	@Override
	public int getAmbientColor()
	{
		return settings.getAmbientColor();
	}

	@Override
	public void setAmbientColor(int color)
	{
		settings.setAmbientColor(color);
	}

	@Override
	public ApertureCoating getCoating()
	{
		return settings.getCoating();
	}

	@Override
	public void setCoating(ApertureCoating coating)
	{
		settings.setCoating(coating);
	}

	@Override
	public ViewStyle getStyle()
	{
		return settings.getStyle();
	}

	@Override
	public void setStyle(ViewStyle style)
	{
		settings.setStyle(style);
	}

	public ShapeDescriptor getApertureShape()
	{
		return settings.getApertureShape();
	}

	public boolean setApertureShape(ShapeDescriptor shape)
	{
		return settings.setApertureShape(shape);
	}

	@Override
	public String getSurfaceSkin()
	{
		return settings.getSurfaceSkin();
	}

	@Override
	public void setSurfaceSkin(String skin)
	{
		settings.setSurfaceSkin(skin);
	}

	@Override
	public boolean isPublicLookLabel()
	{
		return settings.isPublicLookLabel();
	}

	public void setPublicLookLabel(boolean enabled)
	{
		settings.setPublicLookLabel(enabled);
	}

	@Override
	public PortalArrivalMode getArrivalMode()
	{
		return settings.getArrivalMode();
	}

	public void setArrivalMode(PortalArrivalMode mode)
	{
		settings.setArrivalMode(mode);
	}

	public boolean isSettingsSyncEnabled()
	{
		return settings.isSettingsSyncEnabled();
	}

	public void setSettingsSyncEnabled(boolean enabled)
	{
		settings.setSettingsSyncEnabled(enabled);
	}

	@Override
	public Box getView()
	{
		return gate.getView();
	}

	public UUID getOwner()
	{
		return owner;
	}

	public void setOwner(UUID owner)
	{
		this.owner = owner;
	}

	@Override
	public boolean isRemote()
	{
		return false;
	}

	@Override
	public World getWorld()
	{
		return getStructure().getWorld();
	}

	@Override
	public Location getCenter()
	{
		return getStructure().getCenter();
	}

	@Override
	public Box getArea()
	{
		return getStructure().getArea();
	}

	@Override
	public void save()
	{
		persistence.save();
	}

	@Override
	public boolean needsSaving()
	{
		return persistence.needsSaving();
	}

	@Override
	public void saveNow() throws IOException
	{
		persistence.saveNow();
	}

	@Override
	public PortalSaveSnapshot prepareSave()
	{
		return persistence.prepareSave();
	}

	@Override
	public void writeSave(PortalSaveSnapshot snapshot) throws IOException
	{
		persistence.writeSave(snapshot);
	}

	@Override
	public void rejectSave()
	{
		persistence.rejectSave();
	}

	@Override
	public void setName(String name)
	{
		super.setName(name);
		save();
	}

	@Override
	public void deleteData()
	{
		persistence.deleteData();
	}
}
