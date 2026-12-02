package me.shirazu.dshmizar.ui.conversation

import com.google.mlkit.genai.common.FeatureStatus
import me.shirazu.dshmizar.LocalEnhancementAvailability
import org.junit.Assert.assertEquals
import org.junit.Test

class ComposerLocalEnhancerTest {
    @Test
    fun `AICore feature states map to distinct composer capabilities`() {
        assertEquals(
            LocalEnhancementAvailability.AVAILABLE,
            MlKitComposerLocalModel.statusOf(FeatureStatus.AVAILABLE),
        )
        assertEquals(
            LocalEnhancementAvailability.DOWNLOADABLE,
            MlKitComposerLocalModel.statusOf(FeatureStatus.DOWNLOADABLE),
        )
        assertEquals(
            LocalEnhancementAvailability.DOWNLOADING,
            MlKitComposerLocalModel.statusOf(FeatureStatus.DOWNLOADING),
        )
        assertEquals(
            LocalEnhancementAvailability.UNAVAILABLE,
            MlKitComposerLocalModel.statusOf(FeatureStatus.UNAVAILABLE),
        )
        assertEquals(
            LocalEnhancementAvailability.UNAVAILABLE,
            MlKitComposerLocalModel.statusOf(null),
        )
    }
}
