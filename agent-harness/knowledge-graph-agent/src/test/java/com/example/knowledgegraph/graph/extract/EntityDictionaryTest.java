package com.example.knowledgegraph.graph.extract;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class EntityDictionaryTest {

    private final EntityDictionary dictionary = EntityDictionary.defaults();

    @Test
    void findsExactNameAndAlias() {
        assertThat(dictionary.find("保价服务"))
                .get()
                .extracting(EntityDictionary.Entry::name)
                .isEqualTo("保价服务");
        assertThat(dictionary.find("保价"))
                .get()
                .extracting(EntityDictionary.Entry::name)
                .isEqualTo("保价服务");
        assertThat(dictionary.find("电子发票"))
                .get()
                .extracting(EntityDictionary.Entry::name)
                .isEqualTo("电子发票");
        assertThat(dictionary.find("不存在")).isEmpty();
    }

    @Test
    void findMentionsUsesLongestMatchInOrder() {
        List<EntityDictionary.Entry> mentions =
                dictionary.findMentions("未保价按运费赔付，保价服务适用于高价值订单。");

        assertThat(mentions)
                .extracting(EntityDictionary.Entry::name)
                .containsExactly("未保价", "运费", "保价服务", "高价值订单");
    }

    @Test
    void findMentionsIsCaseInsensitiveForAscii() {
        List<EntityDictionary.Entry> mentions = dictionary.findMentions("PLUS会员触发补偿");

        assertThat(mentions).extracting(EntityDictionary.Entry::name)
                .containsExactly("plus会员", "补偿");
    }

    @Test
    void findMentionsPrefersLongerEntityOverAlias() {
        List<EntityDictionary.Entry> mentions = dictionary.findMentions("保价赔付需要购买凭证");

        assertThat(mentions).extracting(EntityDictionary.Entry::name)
                .containsExactly("保价赔付", "购买凭证");
    }
}
