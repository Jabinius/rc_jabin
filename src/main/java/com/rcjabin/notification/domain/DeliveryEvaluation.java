package com.rcjabin.notification.domain;

public final class DeliveryEvaluation {
    private final EvaluationType type;
    private final FailureCategory category;
    private final String vendorCode;
    private final String reason;

    private DeliveryEvaluation(EvaluationType type, FailureCategory category, String vendorCode, String reason) {
        this.type = type;
        this.category = category;
        this.vendorCode = vendorCode;
        this.reason = reason;
    }

    public static DeliveryEvaluation success(String vendorCode) {
        return new DeliveryEvaluation(EvaluationType.SUCCESS, null, vendorCode, null);
    }

    public static DeliveryEvaluation retryable(FailureCategory category, String vendorCode, String reason) {
        return new DeliveryEvaluation(EvaluationType.RETRYABLE, category, vendorCode, reason);
    }

    public static DeliveryEvaluation permanent(FailureCategory category, String vendorCode, String reason) {
        return new DeliveryEvaluation(EvaluationType.PERMANENT, category, vendorCode, reason);
    }

    public static DeliveryEvaluation unknown(FailureCategory category, String vendorCode, String reason) {
        return new DeliveryEvaluation(EvaluationType.UNKNOWN, category, vendorCode, reason);
    }

    public EvaluationType getType() { return type; }
    public FailureCategory getCategory() { return category; }
    public String getVendorCode() { return vendorCode; }
    public String getReason() { return reason; }
}
