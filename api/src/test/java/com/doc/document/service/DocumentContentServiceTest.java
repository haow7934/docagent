package com.doc.document.service;

import com.doc.common.exception.BusinessException;
import com.doc.file.storage.MinioStorage;
import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.ListObjectsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.Result;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.ErrorResponse;
import io.minio.messages.Item;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentContentServiceTest {

    @Test
    void storesAllDocumentFormatsInTheSameBucketWithDistinctKeys() throws Exception {
        MinioClient minio = mock(MinioClient.class);
        when(minio.bucketExists(any(BucketExistsArgs.class))).thenReturn(false, true, true);
        DocumentContentService service = new DocumentContentService(new MinioStorage(minio));

        service.saveContent("doc-1", "user-1", "正文");
        service.saveVersionContent("doc-1", "v1", "user-1", "历史");
        service.saveYdocState("doc-1", "user-1", new byte[]{1, 2});

        verify(minio).makeBucket(any(MakeBucketArgs.class));
        ArgumentCaptor<PutObjectArgs> requests = ArgumentCaptor.forClass(PutObjectArgs.class);
        verify(minio, times(3)).putObject(requests.capture());
        assertThat(requests.getAllValues()).extracting(PutObjectArgs::bucket).containsOnly("user-1");
        assertThat(requests.getAllValues()).extracting(PutObjectArgs::object).containsExactly(
                "document-content/doc-1.md", "document-versions/doc-1/v1.md", "document-content/doc-1.ydoc");
        assertThat(requests.getAllValues()).extracting(PutObjectArgs::contentType).containsExactly(
                "text/markdown; charset=UTF-8", "text/markdown; charset=UTF-8", "application/octet-stream");
    }

    @Test
    void deletesTheContentStateAndVersionsFromTheDocumentBucket() throws Exception {
        MinioClient minio = mock(MinioClient.class);
        Item version = mock(Item.class);
        when(version.objectName()).thenReturn("document-versions/doc-1/v1.md");
        when(minio.listObjects(any(ListObjectsArgs.class))).thenReturn(List.of(new Result<>(version)));

        new DocumentContentService(new MinioStorage(minio)).deleteContent("doc-1", "user-1");

        ArgumentCaptor<ListObjectsArgs> listing = ArgumentCaptor.forClass(ListObjectsArgs.class);
        verify(minio).listObjects(listing.capture());
        assertThat(listing.getValue().bucket()).isEqualTo("user-1");
        assertThat(listing.getValue().prefix()).isEqualTo("document-versions/doc-1/");
        ArgumentCaptor<RemoveObjectArgs> deleted = ArgumentCaptor.forClass(RemoveObjectArgs.class);
        verify(minio, times(3)).removeObject(deleted.capture());
        assertThat(deleted.getAllValues()).extracting(RemoveObjectArgs::bucket).containsOnly("user-1");
        assertThat(deleted.getAllValues()).extracting(RemoveObjectArgs::object).containsExactlyInAnyOrder(
                "document-content/doc-1.md", "document-content/doc-1.ydoc", "document-versions/doc-1/v1.md");
    }

    /**
     * 只有对象确实不在才当成"没有"。MinIO 超时也返回 null 的话，协同服务会把文档当空文档打开，
     * 下一次回存就把真实内容盖掉。
     */
    @Test
    void onlyAMissingObjectReadsAsNothing() throws Exception {
        MinioClient minio = mock(MinioClient.class);
        DocumentContentService service = new DocumentContentService(new MinioStorage(minio));

        ErrorResponse noSuchKey = mock(ErrorResponse.class);
        when(noSuchKey.code()).thenReturn("NoSuchKey");
        ErrorResponseException missing = mock(ErrorResponseException.class);
        when(missing.errorResponse()).thenReturn(noSuchKey);
        when(minio.getObject(any(GetObjectArgs.class))).thenThrow(missing);
        assertThat(service.getYdocState("doc-1", "user-1")).isNull();
        assertThat(service.getContent("doc-1", "user-1")).isNull();
        assertThatThrownBy(() -> service.getVersionContent("doc-1", "v1", "user-1"))
                .isInstanceOf(BusinessException.class).hasMessageContaining("版本正文读取失败");

        when(minio.getObject(any(GetObjectArgs.class))).thenThrow(new IOException("timeout"));
        assertThatThrownBy(() -> service.getYdocState("doc-1", "user-1")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.getContent("doc-1", "user-1")).isInstanceOf(BusinessException.class);
    }
}
