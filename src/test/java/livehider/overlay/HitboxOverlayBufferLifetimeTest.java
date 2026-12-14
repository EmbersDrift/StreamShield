package livehider.overlay;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 26.2 moved frame finalisation out of FeatureRenderDispatcher and into RenderBuffers:
 * StagedVertexBuffer.upload() takes GpuBuffers from per-frame pools and only
 * RenderBuffers.endFrame() fences and recycles them. Calling renderAllFeatures() from an
 * overlay without that pairing leaks every buffer it uploads, so assert the pairing survives
 * future edits (a GPU-backed test cannot run on the headless build agents).
 */
class HitboxOverlayBufferLifetimeTest {
    private static final Path SOURCE = Path.of("src/main/java/livehider/overlay/HitboxOverlay.java");

    @Test void submittedFeaturesAreRecycledEveryFrame() throws Exception {
        String source = Files.readString(SOURCE);
        assertTrue(source.contains("renderAllFeatures"),
                "HitboxOverlay should render its isolated submissions");
        assertTrue(source.contains("endFrame"),
                "26.2 has no FeatureRenderDispatcher.endFrame(): HitboxOverlay must call "
                        + "RenderBuffers.endFrame() or every frame leaks >=256 KB GPU buffers");
    }
}
