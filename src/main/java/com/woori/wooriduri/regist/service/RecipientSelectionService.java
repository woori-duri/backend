package com.woori.wooriduri.regist.service;

import com.woori.wooriduri.regist.repository.IndustryTemplateRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class RecipientSelectionService {
    private final IndustryTemplateRepository templates;
    private final ObjectMapper mapper;
    public RecipientSelectionService(IndustryTemplateRepository templates, ObjectMapper mapper) {
        this.templates = templates;
        this.mapper = mapper;
    }

    @Transactional
    public Map<String, Object> save(long templateId, List<String> labels) {
        var template = templates.findById(templateId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "초안을 찾을 수 없습니다."));
        if (!"DRAFT".equals(template.getStatus()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "초안 상태에서만 수정할 수 있습니다.");
        if (labels == null || labels.size() > 3 || labels.stream().anyMatch(label -> label == null || label.isBlank()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "수취 대상은 최대 3개까지 선택할 수 있습니다.");
        ObjectNode recipients = (ObjectNode) mapper.readTree(template.getRecipients());
        Set<String> requested = new LinkedHashSet<>(labels);
        if (requested.size() > 3)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "수취 대상은 최대 3개까지 선택할 수 있습니다.");
        if (requested.size() != labels.size())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "수취 대상이 중복되었습니다.");
        Set<String> available = new LinkedHashSet<>();
        for (var candidate : recipients.path("option_details")) available.add(candidate.path("label").asText());
        if (!available.containsAll(requested))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "초안에 없는 수취 대상입니다.");
        var selectedCodes = recipients.putArray("selected");
        for (var candidate : recipients.path("option_details")) {
            String label = candidate.path("label").asText();
            if (requested.contains(label)) {
                String code = candidate.path("code").asText();
                boolean exists = false;
                for (var selected : selectedCodes) if (code.equals(selected.asText())) exists = true;
                if (!exists) selectedCodes.add(code);
            }
        }
        template.setRecipients(mapper.writeValueAsString(recipients));
        templates.save(template);
        return Map.of("template_id", templateId, "recipients", recipients);
    }
}
