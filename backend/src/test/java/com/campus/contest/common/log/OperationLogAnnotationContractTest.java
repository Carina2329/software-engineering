package com.campus.contest.common.log;

import com.campus.contest.module.review.controller.ReviewController;
import com.campus.contest.module.work.controller.UploadController;
import com.campus.contest.module.work.controller.WorkSubmissionController;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class OperationLogAnnotationContractTest {

    @Test
    void uploadOperationsPersistAopAuditWithoutExistingTransactionalAudit() {
        assertOperation(UploadController.class, "init", "FILE", "UPLOAD_INIT", true);
        assertOperation(UploadController.class, "merge", "FILE", "UPLOAD_MERGE", true);
    }

    @Test
    void workAndReviewOperationsKeepTransactionalAuditAsSingleDatabaseRecord() {
        assertOperation(
                WorkSubmissionController.class,
                "submit",
                "WORK",
                "WORK_SUBMISSION_SUBMIT",
                false
        );
        assertOperation(
                WorkSubmissionController.class,
                "withdraw",
                "WORK",
                "WORK_SUBMISSION_WITHDRAW",
                false
        );
        assertOperation(
                ReviewController.class,
                "saveScores",
                "REVIEW",
                "REVIEW_SCORE_SAVE",
                false
        );
        assertOperation(
                ReviewController.class,
                "submitReview",
                "REVIEW",
                "REVIEW_SCORE_SUBMIT",
                false
        );
    }

    private void assertOperation(
            Class<?> controller,
            String methodName,
            String module,
            String operation,
            boolean persistDb
    ) {
        Method method = Arrays.stream(controller.getDeclaredMethods())
                .filter(candidate -> candidate.getName().equals(methodName))
                .findFirst()
                .orElseThrow();
        OperationLog annotation = method.getAnnotation(OperationLog.class);
        assertThat(annotation).isNotNull();
        assertThat(annotation.module()).isEqualTo(module);
        assertThat(annotation.operation()).isEqualTo(operation);
        assertThat(annotation.persistDb()).isEqualTo(persistDb);
    }
}
