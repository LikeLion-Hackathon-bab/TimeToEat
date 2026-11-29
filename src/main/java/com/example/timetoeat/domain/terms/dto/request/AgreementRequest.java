package com.example.timetoeat.domain.terms.dto.request;

import com.example.timetoeat.domain.terms.entity.TermsType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 동의·철회할 항목들. 본 화면의 버전을 같이 보내서, 그사이 약관이 바뀌었으면 409로 다시 보여 준다. */
public record AgreementRequest(
        @NotEmpty @Size(max = 10) List<@Valid @NotNull Item> agreements) {

    public record Item(@NotNull TermsType type,
                       @NotNull @Size(max = 20) String version,
                       @NotNull Boolean agreed) {
    }
}
