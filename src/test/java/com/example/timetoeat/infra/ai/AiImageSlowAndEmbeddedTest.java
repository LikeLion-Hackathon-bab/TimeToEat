package com.example.timetoeat.infra.ai;

import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.*;

/** 천천히 보내는 서버와 IPv4 를 품은 IPv6 주소로 제한을 피할 수 없어야 한다. */
class AiImageSlowAndEmbeddedTest {

    @Test void slowDripStopsAtTotalTimeout() throws Exception {
        long saved = AiImageFiles.TOTAL_TIMEOUT_MS;
        AiImageFiles.TOTAL_TIMEOUT_MS = 2_000;
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.createContext("/a.jpg", ex -> {
            ex.sendResponseHeaders(200, 0);
            try (OutputStream os = ex.getResponseBody()) {
                for (int i = 0; i < 20; i++) { os.write(0xFF); os.flush(); Thread.sleep(1000); } // 읽기 제한(5초)보다 짧은 간격
            } catch (Exception ignore) {}
        });
        server.start();
        long t0 = System.nanoTime();
        try {
            var e = assertThrows(AiImageFiles.RejectedImageException.class,
                    () -> AiImageFiles.fetch("http://127.0.0.1:" + server.getAddress().getPort() + "/a.jpg"));
            assertTrue(e.getMessage().contains("느림"), e.getMessage());
            assertTrue((System.nanoTime() - t0) / 1_000_000 < 5_000, "전체 제한에서 멈춰야 함");
        } finally {
            AiImageFiles.TOTAL_TIMEOUT_MS = saved;
            server.stop(0);
        }
    }

    @Test void ipv6WrappingInternalIpv4IsInternal() throws Exception {
        for (String a : new String[]{"::127.0.0.1", "::169.254.169.254", "64:ff9b::a9fe:a9fe", "64:ff9b::a00:5", "2002:a9fe:a9fe::1", "2002:7f00:1::"}) {
            assertTrue(ArticleImageFetcher.isInternal(InetAddress.getByName(a)), a);
        }
        for (String a : new String[]{"64:ff9b::808:808", "2002:808:808::1", "2600:1f18::1"}) {
            assertFalse(ArticleImageFetcher.isInternal(InetAddress.getByName(a)), a);
        }
    }
}
