package com.local.smartrecipesbridge.core.recipe

enum class ValidationSeverity {
    ERROR,
}

data class ValidationIssue(
    val code: String,
    val severity: ValidationSeverity = ValidationSeverity.ERROR,
    val stepIndex: Int? = null,
    val fieldPath: String,
    val message: String,
)

data class ValidationResult(
    val issues: List<ValidationIssue>,
) {
    val isValid: Boolean
        get() = issues.none { it.severity == ValidationSeverity.ERROR }

    val errors: List<ValidationIssue>
        get() = issues.filter { it.severity == ValidationSeverity.ERROR }
}
