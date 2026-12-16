package com.znty.rrs.service;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.assertj.core.api.Assertions.assertThat;

/** 证券池调库相关主体 Mapper SQL 口径测试。 */
public class SecurityPoolAdjustRelatedCompanyMapperSqlTest {

    /** 担保人、权益人下拉均应查询当前证券的四类关系主体。 */
    @Test
    public void relatedCompanyQueryShouldUseFourRelationTypesForAllBonds() throws Exception {
        String xml = readMapper();
        String select = selectBlock(xml, "queryRelatedRatingCompanyList");

        assertThat(select)
                .contains("issuer.s_info_typecode IN (115004000, 115203000, 115200000, 115201000)")
                .contains("WHEN 115004000 THEN 1")
                .contains("WHEN 115203000 THEN 2")
                .contains("WHEN 115200000 THEN 3")
                .contains("WHEN 115201000 THEN 4")
                .contains("PARTITION BY issuer.s_info_windcode, issuer.s_info_compcode, issuer.s_info_typecode")
                .contains("LEFT JOIN ranked_grade")
                .doesNotContain("grade.total_score IS NOT NULL")
                .contains("ORDER BY eligible.relation_sort_no ASC")
                .containsPattern(",\\s*grade\\.ts\\s+DESC")
                .doesNotContain("每个主体仅保留优先级最高")
                .doesNotContain("security.abs_flag")
                .doesNotContain("security.guarant_flag")
                .doesNotContain("issuer.used = 1");
    }

    /** 批量调库共用查询同样应对所有证券返回四类关系主体。 */
    @Test
    public void commonRelatedCompanyQueryShouldUseFourRelationTypesForAllBonds() throws Exception {
        Path path = Paths.get("src", "main", "resources", "mapper", "CommonMapper.xml");
        String xml = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
        String select = selectBlock(xml, "queryGuarantorGradeList");

        assertThat(select)
                .contains("issuer.s_info_typecode IN (115004000, 115203000, 115200000, 115201000)")
                .contains("WHEN 115004000 THEN 1")
                .contains("WHEN 115203000 THEN 2")
                .contains("WHEN 115200000 THEN 3")
                .contains("WHEN 115201000 THEN 4")
                .contains("PARTITION BY issuer.s_info_windcode, issuer.s_info_compcode, issuer.s_info_typecode")
                .contains("LEFT JOIN ranked_grade")
                .doesNotContain("grade.total_score IS NOT NULL")
                .contains("ORDER BY eligible.security_code ASC")
                .containsPattern(",\\s*eligible\\.guarantor_sort_no\\s+ASC")
                .containsPattern(",\\s*grade\\.ts\\s+DESC")
                .doesNotContain("每个证券和主体仅保留优先级最高")
                .doesNotContain("security.abs_flag")
                .doesNotContain("security.guarant_flag")
                .doesNotContain("issuer.used = 1");
    }

    /** 自选权益人列表、单条防伪与批量防伪必须采用两段式查询，第一段单表查 Wind 公司简介且不跨库关联内评视图 */
    @Test
    public void selfSelectedRightsHolderQueriesShouldUseWindCompIntroductionTwoStage() throws Exception {
        String xml = readMapper();
        assertThat(xml).doesNotContain("id=\"querySelfSelectedRightsHolderPage\"");

        String listSelect = selectBlock(xml, "querySelfSelectedRightsHolderList");
        assertThat(listSelect)
                .contains("FROM ais_inv_ods.wind_compintroduction company")
                .contains("company.COMP_ID AS company_code")
                .contains(", company.COMP_NAME AS company_name")
                .contains("company.COMP_NAME LIKE CONCAT('%', #{companyName}, '%')")
                .contains("LIMIT 100")
                .doesNotContain("COALESCE")
                .doesNotContain("NULLIF")
                .doesNotContain("COMP_SNAME")
                .doesNotContain("IS NOT NULL")
                .doesNotContain("t_inv_company")
                .doesNotContain("v_inv_grade_result")
                .doesNotContain("wind_cbondissuerrating")
                .doesNotContain("GROUP BY")
                .doesNotContain("JOIN");

        String byCodeSelect = selectBlock(xml, "querySelfSelectedRightsHolderByCode");
        assertThat(byCodeSelect)
                .contains("FROM ais_inv_ods.wind_compintroduction company")
                .contains("company.COMP_ID AS company_code")
                .contains(", company.COMP_NAME AS company_name")
                .contains("company.COMP_ID = #{companyCode}")
                .contains("LIMIT 1")
                .doesNotContain("COALESCE")
                .doesNotContain("NULLIF")
                .doesNotContain("COMP_SNAME")
                .doesNotContain("IS NOT NULL")
                .doesNotContain("t_inv_company")
                .doesNotContain("v_inv_grade_result")
                .doesNotContain("GROUP BY")
                .doesNotContain("JOIN");

        String innerGradeSelect = selectBlock(xml, "querySelfSelectedInnerGradeList");
        assertThat(innerGradeSelect)
                .contains("FROM ais_inv_analysis.v_inv_grade_result grade")
                .contains("ORDER BY grade.ts DESC")
                .doesNotContain("wind_compintroduction");

        String outerRatingSelect = selectBlock(xml, "querySelfSelectedOuterRatingList");
        assertThat(outerRatingSelect)
                .contains("FROM ais_inv_ods.wind_cbondissuerrating rating")
                .contains("dict_external_rating_agency")
                .doesNotContain("wind_compintroduction")
                .doesNotContain("v_inv_grade_result");

        String batchAdjustXml = new String(
                Files.readAllBytes(Paths.get("src", "main", "resources", "mapper", "BatchSecurityPoolAdjustMapper.xml")),
                StandardCharsets.UTF_8);
        assertThat(batchAdjustXml).doesNotContain("querySelfSelectedRightsHolderPage");

        String batchCheckXml = new String(
                Files.readAllBytes(Paths.get("src", "main", "resources", "mapper", "BatchSecurityCheckMapper.xml")),
                StandardCharsets.UTF_8);
        String batchCompanySelect = selectBlock(batchCheckXml, "querySelfSelectedCompanies");
        assertThat(batchCompanySelect)
                .contains("FROM ais_inv_ods.wind_compintroduction company")
                .contains("company.COMP_ID AS company_code")
                .contains(", company.COMP_NAME AS company_name")
                .contains("company.COMP_ID IN")
                .doesNotContain("COALESCE")
                .doesNotContain("NULLIF")
                .doesNotContain("COMP_SNAME")
                .doesNotContain("IS NOT NULL")
                .doesNotContain("t_inv_company")
                .doesNotContain("v_inv_grade_result")
                .doesNotContain("GROUP BY")
                .doesNotContain("JOIN");
        assertThat(batchCheckXml)
                .doesNotContain("querySelfSelectedInnerGradeList")
                .doesNotContain("querySelfSelectedOuterRatingList");
    }

    /** AIS 主体 Demo 的 Wind 主体编码应与评级、发行人关系表保持无后缀一致。 */
    @Test
    public void companyDemoWindCodesShouldNotUseWiSuffix() throws Exception {
        Path path = Paths.get("sql", "ais_inv_analysis_demo_data.sql");
        String sql = new String(Files.readAllBytes(path), StandardCharsets.UTF_8);

        assertThat(sql)
                .contains("'C10001'")
                .doesNotContain(".WI");
    }

    /** 调库详情的指定快照和最新快照都应返回普通权益人与自选权益人。 */
    @Test
    public void securitySnapshotDetailShouldReturnRightsHolderNames() throws Exception {
        String xml = readMapper();

        for (String queryId : new String[]{
                "querySecuritySnapshotDetailByAdjustLogId",
                "queryLatestSecuritySnapshotDetailByWindCode"}) {
            assertThat(selectBlock(xml, queryId))
                    .contains("snap.abs_originator_name")
                    .contains("snap.company_selector")
                    .contains("snap.inner_guarantor_rating");
        }
    }

    /** 读取证券池调库 Mapper XML。 */
    private String readMapper() throws Exception {
        Path path = Paths.get("src", "main", "resources", "mapper", "SecurityPoolAdjustMapper.xml");
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    /** 截取指定 select 标签内容。 */
    private String selectBlock(String xml, String queryId) {
        String marker = "<select id=\"" + queryId + "\"";
        int start = xml.indexOf(marker);
        assertThat(start).as(queryId + " 应存在").isGreaterThanOrEqualTo(0);
        int end = xml.indexOf("</select>", start);
        assertThat(end).as(queryId + " 应闭合").isGreaterThan(start);
        return xml.substring(start, end + "</select>".length());
    }
}
