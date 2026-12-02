package com.example.timetoeat.domain.article.service;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 글쓴이가 직접 고를 수 있는 메뉴 목록(resources/menu/menus.tsv, 코드·이름·다른 이름, 525개).
 * Client 가 메뉴 사진에 쓰는 categories.json 과 같은 코드·이름이다. 식별불가·blank·숟가락·시험용 코드는 뺐다.
 * 이름은 Client 가 보낸 값이 아니라 이 목록에서 꺼내 저장한다.
 * 직접 적은 이름이 목록 이름이나 다른 이름과 같으면 그 메뉴로 맞춘다(#454).
 */
@Component
public class MenuCatalog {

    static final String RESOURCE = "menu/menus.tsv";

    private final Map<String, String> labels;
    private final Map<String, String> codeByName;

    public MenuCatalog() {
        this(new Loaded());
    }

    MenuCatalog(Map<String, String> labels) {
        this(labels, Map.of());
    }

    MenuCatalog(Map<String, String> labels, Map<String, List<String>> aliases) {
        this.labels = Collections.unmodifiableMap(labels);
        Map<String, String> byName = new HashMap<>();
        // 이름이 먼저, 다른 이름은 그다음. 다른 이름이 여러 메뉴에 걸리면(예: "케이크") 맞추지 않는다
        Map<String, String> byAlias = new HashMap<>();
        Set<String> ambiguous = new HashSet<>();
        labels.forEach((code, label) -> byName.putIfAbsent(MenuName.key(label), code));
        aliases.forEach((code, names) -> names.forEach(n -> {
            String k = MenuName.key(n);
            String prev = byAlias.putIfAbsent(k, code);
            if (prev != null && !prev.equals(code)) ambiguous.add(k);
        }));
        byAlias.forEach((k, code) -> {
            if (!ambiguous.contains(k)) byName.putIfAbsent(k, code);
        });
        this.codeByName = Collections.unmodifiableMap(byName);
    }

    private MenuCatalog(Loaded loaded) {
        this(loaded.labels, loaded.aliases);
    }

    /** 이름이나 다른 이름이 정확히 같은 목록 메뉴 코드(공백·대소문자 무시). */
    public Optional<String> codeOfName(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(codeByName.get(MenuName.key(name)));
    }

    public Optional<String> labelOf(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(labels.get(code));
    }

    public int size() {
        return labels.size();
    }

    private static final class Loaded {
        final Map<String, String> labels = new LinkedHashMap<>();
        final Map<String, List<String>> aliases = new LinkedHashMap<>();

        Loaded() {
            load(labels, aliases);
        }
    }

    private static void load(Map<String, String> map, Map<String, List<String>> aliases) {
        try (var in = new BufferedReader(new InputStreamReader(
                new ClassPathResource(RESOURCE).getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] cols = line.split("\t");
                if (cols.length < 2 || cols.length > 3 || cols[0].isBlank() || cols[1].isBlank()) {
                    throw new IllegalStateException(RESOURCE + " 줄 형식이 틀렸습니다: " + line);
                }
                String code = cols[0].trim();
                if (map.put(code, cols[1].trim()) != null) {
                    throw new IllegalStateException(RESOURCE + " 코드가 겹칩니다: " + code);
                }
                if (cols.length == 3) {
                    aliases.put(code, Arrays.stream(cols[2].split(",")).map(String::trim).filter(a -> !a.isEmpty()).toList());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(RESOURCE + " 를 읽지 못했습니다.", e);
        }
        if (map.isEmpty()) throw new IllegalStateException(RESOURCE + " 가 비었습니다.");
    }
}
