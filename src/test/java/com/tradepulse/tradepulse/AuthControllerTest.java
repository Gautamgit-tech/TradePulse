package com.tradepulse.tradepulse;

import com.tradepulse.tradepulse.controller.AuthController;
import com.tradepulse.tradepulse.dto.AuthResponse;
import com.tradepulse.tradepulse.dto.UserProfileResponse;
import com.tradepulse.tradepulse.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthControllerTest {

    @Test
    void versionedGuestRouteReturnsAnIndependentTokenAndWalletProfile() throws Exception {
        AuthService authService = mock(AuthService.class);
        when(authService.guestLogin()).thenReturn(new AuthResponse("guest.jwt.token",
                new UserProfileResponse("guest-1", "guest@demo.invalid",
                        "Guest Trader", new BigDecimal("100000.00"))));
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new AuthController(authService)).build();

        mockMvc.perform(post("/api/v1/auth/guest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value("guest.jwt.token"))
                .andExpect(jsonPath("$.user.id").value("guest-1"))
                .andExpect(jsonPath("$.user.availableCash").value(100000.00));
    }
}
