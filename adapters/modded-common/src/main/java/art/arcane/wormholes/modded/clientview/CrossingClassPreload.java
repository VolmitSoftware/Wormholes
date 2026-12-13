package art.arcane.wormholes.modded.clientview;

import java.util.List;

/**
 * Loads the classes the first seamless crossing runs, on a background thread when the server starts. The crossing tick
 * is the first to use them, and loading them there costs that tick about 12 ms.
 */
final class CrossingClassPreload {
    static final List<String> CLASSES = List.of(
        "art.arcane.wormholes.render.client.session.SeamlessCrossCheck",
        "art.arcane.wormholes.render.client.session.SeamlessCrossCheck$Server",
        "art.arcane.wormholes.render.client.session.SeamlessCrossCheck$Refusal",
        "art.arcane.wormholes.modded.MinecraftPortalRegistry$Passage",
        "art.arcane.wormholes.modded.MinecraftPortalRegistry$Departure",
        "art.arcane.wormholes.modded.MinecraftPortalRegistry$Flight",
        "art.arcane.wormholes.modded.clientview.MinecraftSeamlessTravel$Refused",
        "art.arcane.wormholes.modded.clientview.MinecraftSeamlessTravel$Flight",
        "art.arcane.wormholes.modded.clientview.MinecraftClientViewService$Seamless",
        "art.arcane.wormholes.modded.clientview.MinecraftClientViewService$SeamlessTicket",
        "art.arcane.wormholes.hook.TraversalPhase",
        "art.arcane.wormholes.rules.RuleDocument",
        "art.arcane.wormholes.rules.RuleOutcome",
        "art.arcane.wormholes.rules.RuleOutcome$Kind",
        "art.arcane.wormholes.rules.TraversalProfile",
        "art.arcane.wormholes.rules.ChargePool",
        "art.arcane.wormholes.rules.CompiledRules",
        "art.arcane.wormholes.rules.KeyItemUses$Host",
        "art.arcane.wormholes.rules.RuleAdmission$Attempt",
        "art.arcane.wormholes.rules.RuleAdmission$Allow",
        "art.arcane.wormholes.rules.RuleAdmission$DeferredWarmup",
        "art.arcane.wormholes.rules.WarmupTracker$Anchor",
        "art.arcane.wormholes.rules.PortalCooldowns",
        "art.arcane.wormholes.rules.PortalCooldowns$Key",
        "art.arcane.wormholes.modded.MinecraftRules$State",
        "art.arcane.wormholes.modded.MinecraftRules$Reserved",
        "art.arcane.wormholes.modded.MinecraftRuleCostSubject",
        "art.arcane.wormholes.modded.MinecraftRuleEvaluation",
        "art.arcane.wormholes.modded.MinecraftRuleEvaluation$Options",
        "art.arcane.wormholes.modded.MinecraftArrivalPose",
        "art.arcane.wormholes.modded.MinecraftTraversalContext",
        "art.arcane.wormholes.modded.MinecraftTraversalContext$Location",
        "art.arcane.wormholes.modded.MinecraftTraversalContext$Destination",
        "art.arcane.wormholes.api.traversal.TraversalKind",
        "art.arcane.wormholes.api.traversal.TraversalText",
        "art.arcane.wormholes.api.traversal.TraversalOutcome",
        "art.arcane.wormholes.api.traversal.TraversalDecision",
        "art.arcane.wormholes.api.traversal.internal.TraversalCostEngine$Admission",
        "art.arcane.wormholes.api.traversal.internal.TraversalCostEngine$Ticket",
        "art.arcane.wormholes.api.traversal.internal.TraversalCostEngine$SettlementRequest",
        "art.arcane.wormholes.api.traversal.internal.TraversalCostEngine$Completion",
        "art.arcane.wormholes.api.traversal.internal.TraversalCostFailureMode",
        "art.arcane.wormholes.api.traversal.internal.TraversalSettlement",
        "art.arcane.wormholes.modded.MinecraftTravelCosts$Admission",
        "art.arcane.wormholes.modded.MinecraftTraversalCues",
        "art.arcane.wormholes.transit.TraversalCues",
        "art.arcane.wormholes.modded.MinecraftTraversalCompletion",
        "art.arcane.wormholes.modded.MinecraftTraversalCompletion$Status",
        "art.arcane.wormholes.modded.WormholesModRuntime$TeleportScope",
        "art.arcane.wormholes.modded.seamless.SeamlessMove",
        "art.arcane.wormholes.modded.seamless.SeamlessMove$Steps",
        "art.arcane.wormholes.modded.seamless.MinecraftSeamlessMove",
        "art.arcane.wormholes.modded.seamless.MinecraftSeamlessMove$Context",
        "art.arcane.wormholes.modded.seamless.RemoteViewer",
        "art.arcane.wormholes.modded.seamless.RemoteRoutes$Return",
        "art.arcane.wormholes.modded.seamless.RemoteRoutes$HandOver",
        "art.arcane.wormholes.modded.seamless.RemoteRoutes$HandOverColumn",
        "art.arcane.wormholes.modded.seamless.RemoteRoutes$ArrivalHold",
        "art.arcane.wormholes.modded.seamless.HandoverLeases$Batch");

    private CrossingClassPreload() {
    }

    static void start(ClassLoader loader) {
        Thread thread = new Thread(() -> load(loader), "Wormholes crossing preload");
        thread.setDaemon(true);
        thread.start();
    }

    static void load(ClassLoader loader) {
        for (int index = 0; index < CLASSES.size(); index++) {
            try {
                Class.forName(CLASSES.get(index), false, loader);
            } catch (ClassNotFoundException missing) {
                throw new IllegalStateException("The crossing class " + CLASSES.get(index) + " no longer exists", missing);
            }
        }
    }
}
