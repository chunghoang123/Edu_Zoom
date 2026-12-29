package com.eduroom.backend.web;

import com.eduroom.backend.security.CurrentUser;
import com.eduroom.backend.service.MaterialService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/materials")
@Tag(name = "Kho tài liệu", description = "Siêu dữ liệu và tệp nhị phân học liệu")
public class MaterialController {

    private final MaterialService materialService;

    public MaterialController(MaterialService materialService) {
        this.materialService = materialService;
    }

    public record CreateMaterialRequest(
            @NotBlank(message = "Tên tài liệu không được để trống") String name,
            String type,
            @Min(value = 0, message = "Dung lượng không hợp lệ") Long sizeBytes,
            Long classId,
            String color,
            String storageKey,
            String contentType,
            String folderPath,
            Long organizationId) {
    }

    @GetMapping
    @Operation(summary = "Danh sách tài liệu (tìm theo tên/loại: pdf|doc|video|slide|image)")
    public List<MaterialService.MaterialDto> list(
            @RequestParam(name = "q", required = false) String q,
            @RequestParam(name = "search", required = false) String search,
            @RequestParam(required = false) String type) {
        return materialService.list(CurrentUser.require(), q != null ? q : search, type);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Thêm tài liệu mới vào kho (metadata)")
    public MaterialService.MaterialDto create(@Valid @RequestBody CreateMaterialRequest request) {
        return materialService.create(CurrentUser.require(), new MaterialService.CreateMaterialCommand(
                request.name(), request.type(), request.sizeBytes(), request.classId(), request.color(),
                request.storageKey(), request.contentType(), request.folderPath(), request.organizationId()));
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Tải tệp nhị phân lên kho tài liệu")
    public MaterialService.MaterialDto upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String name,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Long classId,
            @RequestParam(required = false) String folderPath,
            @RequestParam(required = false) String color,
            @RequestParam(required = false) Long organizationId) {
        return materialService.upload(CurrentUser.require(), file, name, type, classId, folderPath, color, organizationId);
    }

    @GetMapping("/{id}/download")
    @Operation(summary = "Tải xuống tệp học liệu theo ID")
    public ResponseEntity<Resource> download(
            @PathVariable long id,
            @RequestParam(value = "inline", defaultValue = "false") boolean inline) {
        MaterialService.DownloadPayload payload = materialService.loadForDownload(id, CurrentUser.require());
        ContentDisposition disposition = ContentDisposition.builder(inline ? "inline" : "attachment")
                .filename(payload.fileName(), StandardCharsets.UTF_8)
                .build();
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_TYPE, payload.contentType())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString());
        try {
            long len = payload.resource().contentLength();
            if (len >= 0) {
                builder.contentLength(len);
            }
        } catch (IOException ignored) {
        }
        return builder.body(payload.resource());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Xóa mềm tài liệu (chủ sở hữu/quản trị)")
    public void delete(@PathVariable long id) {
        materialService.delete(id, CurrentUser.require());
    }
}
