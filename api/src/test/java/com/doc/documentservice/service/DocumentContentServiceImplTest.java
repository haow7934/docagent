package com.doc.documentservice.service;

import com.doc.common.exception.BusinessException;
import com.doc.documentservice.service.impl.DocumentContentServiceImpl;
import io.minio.GetObjectArgs;
import io.minio.MinioClient;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.ErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentContentServiceImplTest {

    /**
     * 只有对象确实不在才当成"没有"。MinIO 超时也返回 null 的话，协同服务会把文档当空文档打开，
     * 下一次回存就把真实内容盖掉。
     */
    @Test
    void onlyAMissingObjectReadsAsNothing() throws Exception {
        MinioClient minio = mock(MinioClient.class);
        DocumentContentServiceImpl service = new DocumentContentServiceImpl();
        ReflectionTestUtils.setField(service, "minioClient", minio);

        ErrorResponse noSuchKey = mock(ErrorResponse.class);
        when(noSuchKey.code()).thenReturn("NoSuchKey");
        ErrorResponseException missing = mock(ErrorResponseException.class);
        when(missing.errorResponse()).thenReturn(noSuchKey);
        when(minio.getObject(any(GetObjectArgs.class))).thenThrow(missing);
        assertThat(service.getYdocState("doc-1", "user-1")).isNull();
        assertThat(service.getContent("doc-1", "user-1")).isNull();

        when(minio.getObject(any(GetObjectArgs.class))).thenThrow(new IOException("timeout"));
        assertThatThrownBy(() -> service.getYdocState("doc-1", "user-1")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.getContent("doc-1", "user-1")).isInstanceOf(BusinessException.class);
    }
}
