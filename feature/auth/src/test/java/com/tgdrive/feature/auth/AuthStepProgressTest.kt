package com.tgdrive.feature.auth

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AuthStepProgressTest {

    @Test
    fun `authStepProgress maps every AuthStep to monotonically advancing stages`() {
        assertEquals(1 to 4, authStepProgress(AuthStep.ApiCreds))
        assertEquals(2 to 4, authStepProgress(AuthStep.Phone))
        assertEquals(2 to 4, authStepProgress(AuthStep.QrLogin))
        assertEquals(3 to 4, authStepProgress(AuthStep.Code))
        assertEquals(3 to 4, authStepProgress(AuthStep.EmailAddress))
        assertEquals(3 to 4, authStepProgress(AuthStep.EmailCode))
        assertEquals(4 to 4, authStepProgress(AuthStep.Password))
        assertEquals(4 to 4, authStepProgress(AuthStep.Registration))
        assertEquals(4 to 4, authStepProgress(AuthStep.Done))
    }
}
