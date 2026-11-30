-- 내 정보 내려받기 요청(#359). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 형식은 Hibernate 6(MySQL 8)이 DataExportRequest 엔티티에서 만드는 DDL과 같다. 파일 사본은 저장하지 않는다.
CREATE TABLE IF NOT EXISTS data_export_request (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,                   -- READY | EXPIRED
    requested_at DATETIME(6) NOT NULL,             -- Asia/Seoul
    expires_at DATETIME(6) NOT NULL,               -- 요청 + 24시간
    last_downloaded_at DATETIME(6) NULL,
    download_count INT NOT NULL DEFAULT 0,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_data_export_request_member_created (member_id, created_at)
);
