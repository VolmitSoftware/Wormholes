package art.arcane.wormholes.config.toml;

import art.arcane.wormholes.util.project.config.ConfigDescription;
import art.arcane.wormholes.util.project.config.ConfigDoc;

@ConfigDoc({
    "Advanced projection compatibility overrides."
})
public class ProjectionConfig {
    public double range = 48.0;
    public int refreshIntervalTicks = 1;
    public double nearPlanePadding = 2.0;
    @ConfigDescription({
        "How far (in blocks) the projected image extends outward past the portal aperture edges.",
        "Raise this if real blocks bleed through at the rim of the projection; each +0.25 widens the rendered window by a quarter block on every side."
    })
    public double aperturePaddingBlocks = 0.75;
    public double frustumCullingRatio = 0.2;
    @ConfigDescription({
        "Angular guard band around Venticular occlusion silhouettes, in degrees.",
        "Higher values reveal hidden blocks earlier while the observer moves, reducing edge bleed at the cost of sending more geometry.",
        "Set to 0 for exact geometric culling without movement compensation."
    })
    public double occlusionRevealMarginDegrees = 1.0;
    public int depthBlocks = 64;
    public int recursivePortalDepth = 3;
    @ConfigDescription("Number of reflections in facing mirrors for modded clients, from 1 to 6. Requires client recursion.")
    public int recursiveMirrorDepth = 6;
    public int stableCellResampleIntervalTicks = 4;
    public boolean clientViewDistanceCap = true;
    public boolean foveatedUnrendering = false;
    public double observerInterestDot = -0.2;
    public double sideGraceDot = 0.12;
    public int maxProjectorsPerTick = 24;
    public int maxPortalsPerObserverTick = 4;
    @ConfigDescription({
        "Soft projection frame budget in microseconds per execution thread and manager tick, including final claim flushing.",
        "Recent observer costs predict whether more block work fits; large geometry scans yield at the deadline while committed views and entity updates remain available.",
        "Pending scans continue between scheduled refresh ticks without starting unrelated refreshes early.",
        "Finalization and required cleanup can exceed the budget. Set to 0 for unlimited frame time."
    })
    public int maxFrameMicros = 30_000;
    @ConfigDescription({
        "Maximum player-owner reconciliation frames admitted per tick across normal projection and surface skins.",
        "Existing observer state has priority while a rotating share remains available for discovery."
    })
    public int maxNewObserverScansPerTick = 64;
    public int interestGraceTicks = 5;
    @ConfigDescription({
        "Number of complete startup projection sends after a view is created.",
        "One pass establishes the client view; raise this only to diagnose a packet intermediary that loses initial block changes."
    })
    public int initialResendPasses = 1;
    @ConfigDescription({
        "Hard ceiling on how many candidate block positions a single portal may scan in one pass.",
        "Budget fitting removes lateral padding first so normal close-range views keep their configured depth;",
        "depth is shortened only when the aperture-aligned scan still exceeds this ceiling.",
        "An aperture that cannot fit even at zero depth stays empty instead of exceeding the ceiling.",
        "Set to 0 to disable the ceiling (not recommended: the through-portal scan can then cost millions of cells)."
    })
    public int maxProjectedCells = 250000;
    @ConfigDescription({
        "Build the portal-scoped projection stage (destination sampling, block-state transform, buried-cell culling) once per portal and share it between every observer.",
        "Off falls back to per-observer sampling for every cell."
    })
    public boolean sharedPlate = true;
    @ConfigDescription("Worker threads that build shared view plates from region snapshots and remote views.")
    public int plateWorkers = 2;
    @ConfigDescription({
        "Keep already-sent projected cells in place when they leave the projection cone behind a local wall or turn hidden behind nearer destination blocks, so nobody can see them.",
        "Held cells cost no packets; they revert to the real blocks when the portal closes, the local wall changes, the destination changes, another portal's projection covers the cells in front of them, or the observer crosses the portal plane."
    })
    public boolean holdInvisibleClaims = true;
    @ConfigDescription("Upper bound on held cells per portal and observer; the oldest held cells revert first once it is exceeded.")
    public int maxHeldCellsPerPortal = 65536;
    @ConfigDescription({
        "Horizontal camera field of view, in degrees, that gives a portal full refresh priority when the per-observer portal budget is scarce; the vertical extent follows a 16:9 screen.",
        "Portals just outside the view and portals already scanned from the observer's current position refresh at reduced priority; portals behind the camera keep what they already show and refresh only when starved."
    })
    public double gazeFovDegrees = 110.0;
    @ConfigDescription("Ticks of head-turn prediction: a portal about to enter the camera cone at the current turn speed is treated as already in view.")
    public int gazeLookaheadTicks = 3;
    @ConfigDescription("A portal that has not refreshed for this many ticks is refreshed next regardless of where the observer looks.")
    public int gazeMaxStarveTicks = 20;
    @ConfigDescription("Finish a projection pass (occlusion filtering and commit) in the same tick its geometry scan completes when frame budget remains.")
    public boolean finishInSlot = true;
    @ConfigDescription({
        "Keep a world-level cache of 16x16x16 block sections that every projector reads instead of querying the world block by block.",
        "Buried-cell culling is computed once per cached section, and unloaded chunks load asynchronously instead of on the server thread.",
        "Off reads the live world for every sample. Folia servers always use region snapshots instead."
    })
    public boolean sectionCache = true;
    @ConfigDescription("Memory the section cache may hold, in megabytes; the least recently read sections are evicted first.")
    public int sectionCacheMaxMb = 64;
    @ConfigDescription({
        "Chunks the section cache may capture per server tick.",
        "Sections that do not fit the budget are read from the live world until a later tick captures them."
    })
    public int sectionCacheChunksPerTick = 16;
    @ConfigDescription({
        "Ticks before a cached section is captured again on its next read.",
        "Tracked block changes refresh sections immediately; this interval bounds how long changes that raise no block event stay stale."
    })
    public int sectionCacheTtlTicks = 200;
    @ConfigDescription({
        "Build shared view plates for random-teleport portals, keyed by the destination route.",
        "Off samples random-teleport destinations per observer for every cell."
    })
    public boolean rtpPlates = true;
    @ConfigDescription({
        "Most blocks a shared view plate extends past the aperture sideways, capped by each portal's own lateral pad.",
        "Cells outside the plate are sampled per observer."
    })
    public int plateLateralClampBlocks = 40;
    @ConfigDescription("Destination chunks copied per tick while a shared view plate is captured for building off the main thread.")
    public int plateCaptureChunksPerTick = 8;
    @ConfigDescription({
        "Destination chunks copied per tick for plates a ClientView client is waiting on to show a portal for the first time.",
        "Drawn from its own budget, so it never slows the captures plate-capture-chunks-per-tick paces."
    })
    public int plateUrgentCaptureChunksPerTick = 32;
    @ConfigDescription({
        "Server tick time, in milliseconds, that projections try to leave free. 0 turns the governor off and max-frame-micros alone limits projection work each tick.",
        "When on (Paper and Purpur only), the per-tick projection budget shrinks while the previous tick left less free time than this and grows back while it left more.",
        "A chunk load that a projection pass triggers cannot be interrupted, so a single tick can still exceed the budget."
    })
    public int tickHeadroomTargetMillis = 0;
    @ConfigDescription("Smallest per-tick projection budget, in microseconds, the tick headroom governor may shrink to. Never above max-frame-micros.")
    public int tickHeadroomMinFrameMicros = 5000;

    public ProjectionConfig copy() {
        ProjectionConfig copy = new ProjectionConfig();
        copy.range = range;
        copy.refreshIntervalTicks = refreshIntervalTicks;
        copy.nearPlanePadding = nearPlanePadding;
        copy.aperturePaddingBlocks = aperturePaddingBlocks;
        copy.frustumCullingRatio = frustumCullingRatio;
        copy.occlusionRevealMarginDegrees = occlusionRevealMarginDegrees;
        copy.depthBlocks = depthBlocks;
        copy.recursivePortalDepth = recursivePortalDepth;
        copy.recursiveMirrorDepth = recursiveMirrorDepth;
        copy.stableCellResampleIntervalTicks = stableCellResampleIntervalTicks;
        copy.clientViewDistanceCap = clientViewDistanceCap;
        copy.foveatedUnrendering = foveatedUnrendering;
        copy.observerInterestDot = observerInterestDot;
        copy.sideGraceDot = sideGraceDot;
        copy.maxProjectorsPerTick = maxProjectorsPerTick;
        copy.maxPortalsPerObserverTick = maxPortalsPerObserverTick;
        copy.maxFrameMicros = maxFrameMicros;
        copy.maxNewObserverScansPerTick = maxNewObserverScansPerTick;
        copy.interestGraceTicks = interestGraceTicks;
        copy.initialResendPasses = initialResendPasses;
        copy.maxProjectedCells = maxProjectedCells;
        copy.sharedPlate = sharedPlate;
        copy.plateWorkers = plateWorkers;
        copy.holdInvisibleClaims = holdInvisibleClaims;
        copy.maxHeldCellsPerPortal = maxHeldCellsPerPortal;
        copy.gazeFovDegrees = gazeFovDegrees;
        copy.gazeLookaheadTicks = gazeLookaheadTicks;
        copy.gazeMaxStarveTicks = gazeMaxStarveTicks;
        copy.finishInSlot = finishInSlot;
        copy.sectionCache = sectionCache;
        copy.sectionCacheMaxMb = sectionCacheMaxMb;
        copy.sectionCacheChunksPerTick = sectionCacheChunksPerTick;
        copy.sectionCacheTtlTicks = sectionCacheTtlTicks;
        copy.rtpPlates = rtpPlates;
        copy.plateLateralClampBlocks = plateLateralClampBlocks;
        copy.plateCaptureChunksPerTick = plateCaptureChunksPerTick;
        copy.plateUrgentCaptureChunksPerTick = plateUrgentCaptureChunksPerTick;
        copy.tickHeadroomTargetMillis = tickHeadroomTargetMillis;
        copy.tickHeadroomMinFrameMicros = tickHeadroomMinFrameMicros;
        return copy;
    }
}
