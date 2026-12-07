package kh.sms.jobs;

import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 파일 업로드·다운로드 API.
 * File upload and download API.
 */
// req: API-JOB-02, API-JOB-03
@Tag(name = "13 Files", description = "Uploads and signed downloads (API-JOB-02/03)")
@RestController
@RequestMapping("/api/v1/files")
public class FileController {

    private final FileService files;

    /**
     * 생성자.
     * Creates the controller.
     *
     * @param files file service
     */
    public FileController(FileService files) {
        this.files = files;
    }

    /**
     * 가져오기용 엑셀 업로드.
     * Uploads an Excel file for an import (.xlsx, at most 10 MB).
     *
     * @param file     the file (multipart field {@code file})
     * @param schoolId school the import is for (optional)
     * @return 201 with the stored file
     */
    // req: API-JOB-03
    @PostMapping(path = "/uploads", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FileService.StoredFile> upload(@RequestParam("file") MultipartFile file,
            @RequestParam(required = false) Long schoolId) {
        try {
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(files.upload(file.getOriginalFilename(), file.getBytes(), schoolId));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 짧게 유효한 다운로드 링크.
     * A short-lived download link for one of the caller's files.
     *
     * @param fileId file ID
     * @return the link (never cached)
     */
    // req: API-JOB-02
    @GetMapping("/{fileId}")
    public ResponseEntity<FileService.DownloadLink> link(@PathVariable long fileId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(files.link(fileId));
    }

    /**
     * 서명된 링크로 내려받기.
     * Downloads the file through a signed link.
     *
     * @param fileId    file ID
     * @param expires   link expiry (epoch seconds)
     * @param signature link signature
     * @return the content as an attachment
     */
    // req: API-JOB-02
    @GetMapping("/{fileId}/content")
    public ResponseEntity<InputStreamResource> content(@PathVariable long fileId, @RequestParam long expires,
            @RequestParam String signature) {
        FileService.Download download = files.content(fileId, expires, signature);
        InputStream in = download.content();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(download.file().fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(download.file().contentType()))
                .contentLength(download.file().sizeBytes())
                .body(new InputStreamResource(in));
    }
}
