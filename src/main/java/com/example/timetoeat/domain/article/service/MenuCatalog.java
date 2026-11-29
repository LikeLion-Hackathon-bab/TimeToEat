package com.example.timetoeat.domain.article.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 글쓴이가 직접 고를 수 있는 메뉴 목록(resources/menu/menus.tsv, 코드·이름 401개).
 * Client 가 메뉴 사진에 쓰는 categories.json 과 같은 코드·이름이다. 식별불가·blank·숟가락·시험용 코드는 뺐다.
 * 이름은 Client 가 보낸 값이 아니라 이 목록에서 꺼내 저장한다.
 */
@Component
public class MenuCatalog {

    static final String RESOURCE = "menu/menus.tsv";

    private final Map<String, String> labels;

    public MenuCatalog() {
        this(load());
    }

    MenuCatalog(Map<String, String> labels) {
        this.labels = Collections.unmodifiableMap(labels);
    }

    public Optional<String> labelOf(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(labels.get(code));
    }

    public int size() {
        return labels.size();
    }

    private static Map<String, String> load() {
        Map<String, String> map = new LinkedHashMap<>();
        try (var in = new BufferedReader(new InputStreamReader(
                new ClassPathResource(RESOURCE).getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] cols = line.split("\t");
                if (cols.length != 2 || cols[0].isBlank() || cols[1].isBlank()) {
                    throw new IllegalStateException(RESOURCE + " 줄 형식이 틀렸습니다: " + line);
                }
                map.put(cols[0].trim(), cols[1].trim());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(RESOURCE + " 를 읽지 못했습니다.", e);
        }
        if (map.isEmpty()) throw new IllegalStateException(RESOURCE + " 가 비었습니다.");
        return map;
    }
}
