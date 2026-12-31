package com.pocket.autoledger.parser

import org.junit.Assert.assertEquals
import org.junit.Test

class RuleFeedTest {
    @Test
    fun oldDefaultsFollowRepositoryMoveWithoutReplacingCustomUrls() {
        val base = "https://raw.githubusercontent.com/suakitsu/harvestbill/main/"
        val path = "app/src/main/assets/default_capture_rules.json"
        assertEquals(base + path, DynamicRuleEngine.resolveRuleFeedUrl(null))
        assertEquals(base + path, DynamicRuleEngine.resolveRuleFeedUrl(base + "auto-ledger/" + path))
        val custom = "https://example.org/my-rules.json"
        assertEquals(custom, DynamicRuleEngine.resolveRuleFeedUrl(" $custom "))
    }
}
