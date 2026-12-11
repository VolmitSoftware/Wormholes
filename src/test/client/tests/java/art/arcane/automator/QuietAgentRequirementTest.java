package art.arcane.automator;

public final class QuietAgentRequirementTest {
    public static void main(String[] args) {
        System.clearProperty("automator.hidden");
        System.clearProperty("automator.quietAgent");
        try {
            HiddenRenderer.requireQuietAgent();
            throw new AssertionError("A hidden client started without the quiet agent");
        } catch (IllegalStateException expected) {
            require(expected.getMessage().contains("quiet-agent.jar"), "The failure must name the agent jar");
        }
        System.setProperty("automator.quietAgent", "false");
        try {
            HiddenRenderer.requireQuietAgent();
            throw new AssertionError("A hidden client accepted a disabled quiet agent");
        } catch (IllegalStateException expected) {
        }
        System.setProperty("automator.quietAgent", "true");
        HiddenRenderer.requireQuietAgent();
        System.clearProperty("automator.quietAgent");
        System.setProperty("automator.hidden", "false");
        HiddenRenderer.requireQuietAgent();
        System.clearProperty("automator.hidden");
        System.out.println("Hidden renderer requires the quiet agent");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
