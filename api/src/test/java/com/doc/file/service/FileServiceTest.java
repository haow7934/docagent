package com.doc.file.service;

import com.doc.common.exception.BusinessException;
import com.doc.common.security.RequestUserContext;
import com.doc.file.entity.FileMetadata;
import com.doc.file.mapper.FileMetadataMapper;
import com.doc.file.storage.MinioStorage;
import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileServiceTest {

    private final RequestUserContext requestUserContext = mock(RequestUserContext.class);
    private final FileMetadataMapper fileMetadataMapper = mock(FileMetadataMapper.class);
    private final MinioClient minioClient = mock(MinioClient.class);
    private final FileService service = new FileService(
            requestUserContext, fileMetadataMapper, new MinioStorage(minioClient));

    @BeforeEach
    void setUp() {
        when(requestUserContext.getRequiredUserId()).thenReturn(1L);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\u0089PNG\r\n\u001a\n....",
            "\u00FF\u00D8\u00FF\u00E0..JFIF",
            "GIF89a......",
            "RIFF....WEBPVP8 "
    })
    void storesImages(String content) throws Exception {
        String fileId = service.upload(file("图.png", "image/png", content));

        assertThat(fileId).isNotBlank();
        verify(minioClient).putObject(any(PutObjectArgs.class));
        verify(fileMetadataMapper).insert(any(FileMetadata.class));
    }

    @Test
    void downloadsFromTheRecordedBucketAndClosesTheStream() throws Exception {
        FileMetadata metadata = new FileMetadata();
        metadata.setBucketName("user-7");
        metadata.setObjectKey("shared.png");
        when(fileMetadataMapper.selectByFileId("image")).thenReturn(metadata);
        GetObjectResponse response = mock(GetObjectResponse.class);
        when(response.readAllBytes()).thenReturn(new byte[]{1, 2, 3});
        when(minioClient.getObject(any(GetObjectArgs.class))).thenReturn(response);

        assertThat(service.download("image")).containsExactly(1, 2, 3);
        ArgumentCaptor<GetObjectArgs> request = ArgumentCaptor.forClass(GetObjectArgs.class);
        verify(minioClient).getObject(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo("user-7");
        assertThat(request.getValue().object()).isEqualTo("shared.png");
        verify(response).close();
    }

    // 扩展名和 Content-Type 都写成图片也不行。
    @ParameterizedTest
    @ValueSource(strings = {
            "MZ\u0090\u0000 this is an exe",
            "PK\u0003\u0004 this is a zip",
            "<html><script>alert(1)</script></html>",
            "<svg xmlns=\"http://www.w3.org/2000/svg\"/>",
            "RIFF....WAVEfmt "
    })
    void refusesOtherFilesNamedAsImages(String content) {
        assertThatThrownBy(() -> service.upload(file("图.png", "image/png", content)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仅支持 PNG、JPEG、GIF、WebP 格式的图片");

        verifyNoInteractions(minioClient, fileMetadataMapper);
    }

    @Test
    void refusesAnEmptyFile() {
        assertThatThrownBy(() -> service.upload(file("图.png", "image/png", "")))
                .isInstanceOf(BusinessException.class);

        verifyNoInteractions(minioClient, fileMetadataMapper);
    }

    private static MockMultipartFile file(String name, String contentType, String content) {
        return new MockMultipartFile("file", name, contentType, content.getBytes(StandardCharsets.ISO_8859_1));
    }
}
