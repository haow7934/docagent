package com.doc.file.controller;

import com.doc.file.service.FileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileControllerTest {

    private final FileService fileService = mock(FileService.class);
    private final FileController controller = new FileController();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(controller, "fileService", fileService);
    }

    // 类型写成 application/octet-stream 时，单独打开图片地址会变成下载。
    @ParameterizedTest
    @CsvSource({
            "\u0089PNG....,        image/png",
            "\u00FF\u00D8\u00FF..JFIF, image/jpeg",
            "GIF89a....,           image/gif",
            "RIFF....WEBPVP8,      image/webp"
    })
    void previewsImagesWithTheirOwnType(String content, String type) {
        when(fileService.download("file-1")).thenReturn(content.getBytes(StandardCharsets.ISO_8859_1));

        ResponseEntity<byte[]> response = controller.preview("file-1");

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.valueOf(type));
    }

    @ParameterizedTest
    @ValueSource(strings = {"MZ program", "<html><script>alert(1)</script></html>", "# 文档正文", ""})
    void doesNotReturnOtherFiles(String content) {
        when(fileService.download("file-1")).thenReturn(content.getBytes(StandardCharsets.UTF_8));

        ResponseEntity<byte[]> response = controller.preview("file-1");

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getHeaders().getContentType().isCompatibleWith(MediaType.TEXT_PLAIN)).isTrue();
        assertThat(new String(response.getBody(), StandardCharsets.UTF_8)).isEqualTo("文件预览失败: 该文件不是图片");
    }
}
