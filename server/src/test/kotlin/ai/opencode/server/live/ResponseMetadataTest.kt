package ai.opencode.server.live

import ai.opencode.server.model.*
import org.junit.Assert.*
import org.junit.Test

class ResponseMetadataTest {
    @Test fun keepsOnlyReportedValues() {
        val model=OpenCodeModelRef("model","provider")
        val source=MessagePayload(id="message",type="assistant",
            content=listOf(ContentPartPayload(type="text",text="OK")),model=ModelRefPayload(model),
            time=MessageTimePayload(100.0,425.0),tokens=TokensPayload(4.0,3.0,2.0,TokensPayload.Cache(1.0,0.0)))
        val row=transcriptItems(source).single() as OpenCodeTranscriptItem.AssistantMarkdown
        assertEquals(model,row.recordedModel)
        assertEquals(10,row.recordedTokens)
        assertEquals(325L,row.recordedDurationMs)
        val partial=transcriptItems(source.copy(model=null,tokens=null,time=MessageTimePayload(420.0,30.0))).single() as OpenCodeTranscriptItem.AssistantMarkdown
        assertNull(partial.recordedModel)
        assertNull(partial.recordedTokens)
        assertNull(partial.recordedDurationMs)
    }
}
