package com.rcjabin.notification.provider;

import com.rcjabin.notification.gateway.RawHttpResponse;

public interface SuccessEvaluator {
    boolean isSuccess(RawHttpResponse response);
    String successCode(RawHttpResponse response);
}
