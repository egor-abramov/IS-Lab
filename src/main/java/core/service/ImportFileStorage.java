package core.service;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.errors.ErrorResponseException;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.ServiceUnavailableException;
import okhttp3.OkHttpClient;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

@ApplicationScoped
public class ImportFileStorage {
    private final String bucket = setting("MINIO_BUCKET", "lab1-imports");
    private final OkHttpClient http = new OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build();
    private final MinioClient client = MinioClient.builder()
            .endpoint(setting("MINIO_ENDPOINT", "http://127.0.0.1:9000"))
            .credentials(setting("MINIO_ACCESS_KEY", "lab1minio"), setting("MINIO_SECRET_KEY", "lab1minio-dev"))
            .httpClient(http)
            .build();
    private boolean bucketReady;

    @Transactional(Transactional.TxType.NOT_SUPPORTED)
    public void upload(String key, byte[] body) {
        try {
            ensureBucket();
            client.putObject(PutObjectArgs.builder().bucket(bucket).object(key)
                    .stream(new ByteArrayInputStream(body), body.length, -1)
                    .contentType("application/yaml")
                    .build());
        } catch (Exception e) {
            throw new ServiceUnavailableException("MinIO", 5L, e);
        }
    }

    public InputStream open(String key) {
        try {
            return client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception e) {
            throw new ServiceUnavailableException("MinIO", 5L, e);
        }
    }

    public void remove(String key) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (ErrorResponseException e) {
            if (!"NoSuchBucket".equals(e.errorResponse().code())) {
                throw new ServiceUnavailableException("MinIO", 5L, e);
            }
        } catch (Exception e) {
            throw new ServiceUnavailableException("MinIO", 5L, e);
        }
    }

    private synchronized void ensureBucket() throws Exception {
        if (!bucketReady) {
            if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
                try {
                    client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                } catch (ErrorResponseException e) {
                    if (!"BucketAlreadyOwnedByYou".equals(e.errorResponse().code())) {
                        throw e;
                    }
                }
            }
            bucketReady = true;
        }
    }

    @PreDestroy
    void close() {
        http.dispatcher().executorService().shutdown();
        http.connectionPool().evictAll();
    }

    private static String setting(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }
}
