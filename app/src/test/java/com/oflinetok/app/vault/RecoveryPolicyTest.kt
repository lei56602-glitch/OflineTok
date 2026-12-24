package com.oflinetok.app.vault

import org.junit.Assert.*
import org.junit.Test

class RecoveryPolicyTest {
    @Test fun singleQuestionAndShortNonblankAnswer(){
        assertTrue(RecoveryPolicy.validQuestions(listOf("私人问题？")))
        assertTrue(RecoveryPolicy.validAnswers(listOf("答案")))
        assertFalse(RecoveryPolicy.validAnswers(listOf("  ")))
        assertFalse(RecoveryPolicy.validQuestions(emptyList()))
        assertFalse(RecoveryPolicy.validAnswers(listOf("a","b")))
    }
    @Test fun legacyThreeAnswersRetainOriginalValidation(){
        assertTrue(RecoveryPolicy.validAnswers(listOf("answer one","answer two","answer three")))
        assertFalse(RecoveryPolicy.validAnswers(listOf("answer one","answer one","answer three")))
        assertFalse(RecoveryPolicy.validAnswers(listOf("short","answer two","answer three")))
    }
}
