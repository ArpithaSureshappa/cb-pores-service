package com.igot.cb.cios.service;

import com.igot.cb.cios.dto.OnboardContentV2Request;
import com.igot.cb.pores.util.ApiResponse;

import java.util.List;

public interface CiosContentServiceV2 {

    /**
     * Onboards the courses of the list, in order, like the v1 onboard API: each one is completed with its mandatory
     * fields and saved as a draft or published. A course that may not be published is skipped, and any other problem
     * stops the call with that error. The answer is the v1 message with the number of published courses out of the
     * courses sent.
     */
    ApiResponse onboardContent(List<OnboardContentV2Request> requests);
}
