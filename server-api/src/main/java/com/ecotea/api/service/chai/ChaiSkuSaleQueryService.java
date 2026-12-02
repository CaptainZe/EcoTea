package com.ecotea.api.service.chai;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ecotea.api.common.constant.ChaiConstant;
import com.ecotea.api.common.enums.base.YesOrNo;
import com.ecotea.api.common.enums.chai.ChaiStatus;
import com.ecotea.api.common.enums.chai.ChaiStockBillStatus;
import com.ecotea.api.common.enums.chai.ChaiStockBillType;
import com.ecotea.api.common.enums.chai.ChaiStockReason;
import com.ecotea.api.common.utils.DictUtils;
import com.ecotea.api.common.utils.chai.ChaiPriceUtil;
import com.ecotea.api.common.utils.chai.ChaiSpecUtil;
import com.ecotea.api.common.utils.chai.ChaiUrlListUtil;
import com.ecotea.api.domain.chai.ChaiSku;
import com.ecotea.api.domain.chai.ChaiStock;
import com.ecotea.api.domain.chai.ChaiStockWh;
import com.ecotea.api.domain.chai.ChaiWarehouse;
import com.ecotea.api.mapper.chai.ChaiSkuMapper;
import com.ecotea.api.mapper.chai.ChaiStockMapper;
import com.ecotea.api.mapper.chai.ChaiStockWhMapper;
import com.ecotea.api.vo.chai.ChaiSkuSaleItemVO;
import com.ecotea.api.vo.chai.ChaiSkuSalePageVO;
import com.ecotea.api.vo.chai.ChaiSkuSaleWhStockVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * ChaiSku 销售只读查询（有货现货）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChaiSkuSaleQueryService {

    private static final String STOCK_IN_SQL =
            "SELECT sku_id FROM chai_stock WHERE total_qty > 0";

    private final ChaiSkuMapper chaiSkuMapper;
    private final ChaiBrandService chaiBrandService;
    private final ChaiExpirationService chaiExpirationService;
    private final ChaiStockMapper chaiStockMapper;
    private final ChaiStockWhMapper chaiStockWhMapper;
    private final ChaiWarehouseQueryService chaiWarehouseQueryService;
    private final ChaiSpuBarcodeQueryService chaiSpuBarcodeQueryService;

    /**
     * 兼容关键词回复等旧调用：全仓有货、不分仓字段、非新回收；过滤对外隐藏。
     */
    public ChaiSkuSalePageVO pageSaleList(String keyword, Long spuId, long page, long size) {
        return pageSaleList(keyword, null, spuId, null, false, false,
                Collections.emptyList(), Collections.emptyList(),
                null, null, null, null, null, null, null, null, null, null, page, size, true);
    }

    /**
     * 兼容仅仓/新回收筛选的旧调用；过滤对外隐藏。
     */
    public ChaiSkuSalePageVO pageSaleList(String keyword, Long spuId, Long whId,
                                          boolean includeWh, boolean recycleRecent,
                                          long page, long size) {
        return pageSaleList(keyword, null, spuId, whId, includeWh, recycleRecent,
                Collections.emptyList(), Collections.emptyList(),
                null, null, null, null, null, null, null, null, null, null, page, size, true);
    }

    /**
     * 上架、未删除、有货 SKU 分页（默认过滤对外隐藏，供对外 H5 / 公众号）。
     */
    public ChaiSkuSalePageVO pageSaleList(String keyword, String barcode, Long spuId, Long whId,
                                          boolean includeWh, boolean recycleRecent,
                                          List<Long> brandIds, List<Integer> types,
                                          BigDecimal priceMin, BigDecimal priceMax,
                                          BigDecimal officialPriceMin, BigDecimal officialPriceMax,
                                          Integer nonSale, Integer year, Integer prodBatch,
                                          long page, long size) {
        return pageSaleList(keyword, barcode, spuId, whId, includeWh, recycleRecent,
                brandIds, types, priceMin, priceMax, officialPriceMin, officialPriceMax,
                nonSale, year, prodBatch, null, null, null, page, size, true);
    }

    /** 兼容带 filterHideExternal、无标记筛的调用。 */
    public ChaiSkuSalePageVO pageSaleList(String keyword, String barcode, Long spuId, Long whId,
                                          boolean includeWh, boolean recycleRecent,
                                          List<Long> brandIds, List<Integer> types,
                                          BigDecimal priceMin, BigDecimal priceMax,
                                          BigDecimal officialPriceMin, BigDecimal officialPriceMax,
                                          Integer nonSale, Integer year, Integer prodBatch,
                                          long page, long size, boolean filterHideExternal) {
        return pageSaleList(keyword, barcode, spuId, whId, includeWh, recycleRecent,
                brandIds, types, priceMin, priceMax, officialPriceMin, officialPriceMax,
                nonSale, year, prodBatch, null, null, null, page, size, filterHideExternal);
    }

    /**
     * 上架、未删除、有货 SKU 分页。
     * barcode：条码精确匹配（有值时优先，不再走 keyword 品牌/品名逻辑）；
     * keyword：先品牌名完全匹配，否则名称模糊；spuId：同款；whId：该仓 qty&gt;0；
     * includeWh：列表填充有货仓简称（无数量）；
     * recycleRecent：近 {@link ChaiConstant#RECYCLE_RECENT_DAYS} 日回收入库，并按最近回收时间倒序；
     * brandIds / types：多选；priceMin / priceMax：售价区间；
     * officialPriceMin / officialPriceMax：官方价区间；
     * nonSale：1 只看非卖品 / 0 不看非卖品 / null 不限（只看非卖品时忽略官方价区间）；
     * year：SKU 年份精确匹配（null 不限）；
     * prodBatch：生产批次精确匹配（null 不限）；
     * hideExternal / coreFlag / tastingFlag：1 是 / 0 否 / null 不限；
     * filterHideExternal：true 时排除 hide_external=1（对外入口）；内部价目/小程序传 false。
     */
    public ChaiSkuSalePageVO pageSaleList(String keyword, String barcode, Long spuId, Long whId,
                                          boolean includeWh, boolean recycleRecent,
                                          List<Long> brandIds, List<Integer> types,
                                          BigDecimal priceMin, BigDecimal priceMax,
                                          BigDecimal officialPriceMin, BigDecimal officialPriceMax,
                                          Integer nonSale, Integer year, Integer prodBatch,
                                          Integer hideExternal, Integer coreFlag, Integer tastingFlag,
                                          long page, long size, boolean filterHideExternal) {
        if (page < 1) {
            page = 1;
        }
        if (size < 1) {
            size = 20;
        }
        if (size > 100) {
            size = 100;
        }

        String kw = keyword == null ? null : keyword.trim();
        String code = barcode == null ? null : barcode.trim();
        List<Long> brandIdList = brandIds == null ? Collections.emptyList() : brandIds;
        List<Integer> typeList = types == null ? Collections.emptyList() : types;
        BigDecimal[] saleRange = normalizePriceRange(priceMin, priceMax);
        BigDecimal min = saleRange[0];
        BigDecimal max = saleRange[1];
        boolean onlyNonSale = YesOrNo.YES.getCode().equals(nonSale);
        boolean excludeNonSale = YesOrNo.NO.getCode().equals(nonSale);
        BigDecimal[] officialRange = onlyNonSale
                ? new BigDecimal[]{null, null}
                : normalizePriceRange(officialPriceMin, officialPriceMax);
        BigDecimal officialMin = officialRange[0];
        BigDecimal officialMax = officialRange[1];

        Long brandIdFromKw = (!StringUtils.hasText(code) && brandIdList.isEmpty())
                ? resolveBrandIdExact(kw) : null;
        String stockInSql = stockInSql(whId);
        long recycleCutoffMs = recycleRecent ? recycleRecentCutoffMs() : 0L;

        LambdaQueryWrapper<ChaiSku> wrapper = new LambdaQueryWrapper<ChaiSku>()
                .eq(ChaiSku::getStatus, ChaiStatus.ONLINE.getCode())
                .eq(ChaiSku::getDeleted, YesOrNo.NO.getCode())
                .inSql(ChaiSku::getId, stockInSql);
        applyHideExternalFilter(wrapper, filterHideExternal);

        if (recycleRecent) {
            wrapper.inSql(ChaiSku::getId, recycleRecentSkuSql(recycleCutoffMs));
        }

        String matchType = "none";
        if (spuId != null) {
            wrapper.eq(ChaiSku::getSpuId, spuId);
            matchType = "spu";
        }

        if (StringUtils.hasText(code)) {
            List<Long> barcodeSpuIds = chaiSpuBarcodeQueryService.resolveSpuIds(code);
            if (barcodeSpuIds.isEmpty()) {
                ChaiSkuSalePageVO empty = new ChaiSkuSalePageVO();
                empty.setTotal(0L);
                empty.setPage(page);
                empty.setSize(size);
                empty.setMatchType("barcode");
                empty.setKeyword(kw);
                empty.setBarcode(code);
                empty.setList(Collections.emptyList());
                return empty;
            }
            wrapper.in(ChaiSku::getSpuId, barcodeSpuIds);
            matchType = "barcode";
        } else if (!brandIdList.isEmpty()) {
            wrapper.in(ChaiSku::getBrand, brandIdList);
            if (!"spu".equals(matchType)) {
                matchType = "brand_filter";
            }
            if (StringUtils.hasText(kw)) {
                wrapper.like(ChaiSku::getName, kw);
                if (!"spu".equals(matchType)) {
                    matchType = "name_like";
                }
            }
        } else if (brandIdFromKw != null) {
            wrapper.eq(ChaiSku::getBrand, brandIdFromKw);
            if (!"spu".equals(matchType)) {
                matchType = "brand_exact";
            }
        } else if (StringUtils.hasText(kw)) {
            wrapper.like(ChaiSku::getName, kw);
            if (!"spu".equals(matchType)) {
                matchType = "name_like";
            }
        }

        if (!typeList.isEmpty()) {
            wrapper.in(ChaiSku::getType, typeList);
        }
        if (min != null) {
            wrapper.ge(ChaiSku::getSalePrice, min);
        }
        if (max != null) {
            wrapper.le(ChaiSku::getSalePrice, max);
        }
        if (onlyNonSale) {
            wrapper.eq(ChaiSku::getNonSale, YesOrNo.YES.getCode());
        } else if (excludeNonSale) {
            wrapper.and(w -> w.eq(ChaiSku::getNonSale, YesOrNo.NO.getCode())
                    .or()
                    .isNull(ChaiSku::getNonSale));
        }
        if (officialMin != null) {
            wrapper.ge(ChaiSku::getOfficialPrice, officialMin);
        }
        if (officialMax != null) {
            wrapper.le(ChaiSku::getOfficialPrice, officialMax);
        }
        if (year != null) {
            wrapper.eq(ChaiSku::getYear, year);
        }
        if (prodBatch != null) {
            wrapper.eq(ChaiSku::getProdBatch, prodBatch);
        }
        applyMarkFlagFilter(wrapper, ChaiSku::getHideExternal, hideExternal);
        applyMarkFlagFilter(wrapper, ChaiSku::getCoreFlag, coreFlag);
        applyMarkFlagFilter(wrapper, ChaiSku::getTastingFlag, tastingFlag);

        if (recycleRecent) {
            // 越新回收的越靠前
            wrapper.last(orderByRecentRecycleSql(recycleCutoffMs));
        } else {
            // 与 admin skuView 一致
            wrapper.orderByDesc(ChaiSku::getYear)
                    .orderByDesc(ChaiSku::getProdBatch)
                    .orderByDesc(ChaiSku::getId);
        }

        Page<ChaiSku> mpPage = chaiSkuMapper.selectPage(new Page<>(page, size), wrapper);
        List<ChaiSku> records = mpPage.getRecords();
        Map<Long, String> brandNameMap = loadBrandNameMap(records);
        Map<Long, String> expirationNameMap = loadExpirationNameMap(records);
        Map<Long, ChaiStock> stockMap = loadStockMap(records);
        Map<Long, Integer> sameSpuCountMap = loadSameSpuSaleCountMap(
                records, whId, recycleRecent, recycleCutoffMs, filterHideExternal);
        Map<Long, List<String>> whShortNamesMap = includeWh
                ? loadWhShortNamesBySkuId(records, stockMap)
                : Collections.emptyMap();
        Map<Long, List<String>> whAliasNamesMap = includeWh
                ? loadWhAliasNamesBySkuId(records, stockMap)
                : Collections.emptyMap();

        List<ChaiSkuSaleItemVO> list = new ArrayList<>();
        for (ChaiSku sku : records) {
            ChaiSkuSaleItemVO vo = toSaleVo(sku, brandNameMap, expirationNameMap, stockMap, sameSpuCountMap);
            if (includeWh) {
                vo.setWhShortNames(whShortNamesMap.getOrDefault(sku.getId(), Collections.emptyList()));
                vo.setWhAliasNames(whAliasNamesMap.getOrDefault(sku.getId(), Collections.emptyList()));
            }
            list.add(vo);
        }

        ChaiSkuSalePageVO result = new ChaiSkuSalePageVO();
        result.setTotal(mpPage.getTotal());
        result.setPage(mpPage.getCurrent());
        result.setSize(mpPage.getSize());
        result.setMatchType(matchType);
        result.setKeyword(kw);
        result.setBarcode(code);
        result.setSpuId(spuId);
        result.setWhId(whId);
        result.setRecycleRecent(recycleRecent);
        result.setList(list);

        log.info("chai sku sale list, keyword={}, barcode={}, spuId={}, whId={}, includeWh={}, recycleRecent={}, brandIds={}, types={}, priceMin={}, priceMax={}, officialPriceMin={}, officialPriceMax={}, nonSale={}, year={}, prodBatch={}, hideExternal={}, coreFlag={}, tastingFlag={}, filterHideExternal={}, matchType={}, page={}, size={}, total={}",
                kw, code, spuId, whId, includeWh, recycleRecent, brandIdList, typeList,
                min, max, officialMin, officialMax, nonSale, year, prodBatch,
                hideExternal, coreFlag, tastingFlag, filterHideExternal,
                matchType, page, size, mpPage.getTotal());
        return result;
    }

    /** 对外入口排除 hide_external=1；null 视同可见。 */
    private static void applyHideExternalFilter(LambdaQueryWrapper<ChaiSku> wrapper,
                                                boolean filterHideExternal) {
        if (!filterHideExternal) {
            return;
        }
        wrapper.and(w -> w.eq(ChaiSku::getHideExternal, YesOrNo.NO.getCode())
                .or()
                .isNull(ChaiSku::getHideExternal));
    }

    /** 标记筛：1=是 / 0=否（含 null）/ null=不限。 */
    private static void applyMarkFlagFilter(LambdaQueryWrapper<ChaiSku> wrapper,
                                            com.baomidou.mybatisplus.core.toolkit.support.SFunction<ChaiSku, ?> column,
                                            Integer flag) {
        if (YesOrNo.YES.getCode().equals(flag)) {
            wrapper.eq(column, YesOrNo.YES.getCode());
        } else if (YesOrNo.NO.getCode().equals(flag)) {
            wrapper.and(w -> w.eq(column, YesOrNo.NO.getCode()).or().isNull(column));
        }
    }

    /** min/max 互换校正；返回 [min, max]。 */
    private static BigDecimal[] normalizePriceRange(BigDecimal priceMin, BigDecimal priceMax) {
        BigDecimal min = priceMin;
        BigDecimal max = priceMax;
        if (min != null && max != null && min.compareTo(max) > 0) {
            return new BigDecimal[]{max, min};
        }
        return new BigDecimal[]{min, max};
    }

    /**
     * 有货上架 SKU 详情；不存在或不可售返回 null。始终带分仓有货明细。默认过滤对外隐藏。
     */
    public ChaiSkuSaleItemVO getSaleDetail(Long id) {
        return getSaleDetail(id, true);
    }

    /**
     * 有货上架 SKU 详情。
     *
     * @param filterHideExternal true 时 hide_external=1 视为不可售（对外）；内部价目传 false
     */
    public ChaiSkuSaleItemVO getSaleDetail(Long id, boolean filterHideExternal) {
        if (id == null) {
            return null;
        }
        LambdaQueryWrapper<ChaiSku> wrapper = new LambdaQueryWrapper<ChaiSku>()
                .eq(ChaiSku::getId, id)
                .eq(ChaiSku::getStatus, ChaiStatus.ONLINE.getCode())
                .eq(ChaiSku::getDeleted, YesOrNo.NO.getCode())
                .inSql(ChaiSku::getId, STOCK_IN_SQL);
        applyHideExternalFilter(wrapper, filterHideExternal);
        ChaiSku sku = chaiSkuMapper.selectOne(wrapper.last("LIMIT 1"));
        if (sku == null) {
            return null;
        }
        List<ChaiSku> records = Collections.singletonList(sku);
        Map<Long, String> brandNameMap = loadBrandNameMap(records);
        Map<Long, String> expirationNameMap = loadExpirationNameMap(records);
        Map<Long, ChaiStock> stockMap = loadStockMap(records);
        Map<Long, Integer> sameSpuCountMap = loadSameSpuSaleCountMap(
                records, null, false, 0L, filterHideExternal);
        ChaiSkuSaleItemVO vo = toSaleVo(sku, brandNameMap, expirationNameMap, stockMap, sameSpuCountMap);
        Map<Long, List<ChaiSkuSaleWhStockVO>> whStockMap = loadWarehouseStocksBySkuId(records, stockMap);
        List<ChaiSkuSaleWhStockVO> stocks = whStockMap.getOrDefault(sku.getId(), Collections.emptyList());
        vo.setWarehouseStocks(stocks);
        List<String> shortNames = new ArrayList<>();
        List<String> aliasNames = new ArrayList<>();
        for (ChaiSkuSaleWhStockVO line : stocks) {
            if (StringUtils.hasText(line.getShortName())) {
                shortNames.add(line.getShortName());
            }
            if (StringUtils.hasText(line.getAlias())) {
                aliasNames.add(line.getAlias());
            }
        }
        vo.setWhShortNames(shortNames);
        vo.setWhAliasNames(aliasNames);
        return vo;
    }

    /**
     * 全仓有货，或指定仓 qty &gt; 0。whId 为 Long，拼接安全。
     */
    private static String stockInSql(Long whId) {
        if (whId == null) {
            return STOCK_IN_SQL;
        }
        return "SELECT s.sku_id FROM chai_stock s "
                + "INNER JOIN chai_stock_wh w ON w.stock_id = s.id "
                + "WHERE w.wh_id = " + whId + " AND w.qty > 0";
    }

    private static long recycleRecentCutoffMs() {
        return System.currentTimeMillis()
                - ChaiConstant.RECYCLE_RECENT_DAYS * 24L * 60L * 60L * 1000L;
    }

    /**
     * 近 N 日事由=回收入库（已过账/归档）的 SKU。
     */
    private static String recycleRecentSkuSql(long cutoffMs) {
        return "SELECT DISTINCT i.sku_id FROM chai_stock_bill_item i "
                + "INNER JOIN chai_stock_bill b ON b.id = i.bill_id "
                + "WHERE b.bill_type = " + ChaiStockBillType.IN.getCode()
                + " AND b.reason = " + ChaiStockReason.RECYCLE.getCode()
                + " AND b.status IN (" + ChaiStockBillStatus.effectiveCodesCsv() + ")"
                + " AND b.create_time >= " + cutoffMs;
    }

    /**
     * 按该 SKU 最近一次符合条件的回收入库时间倒序。
     */
    private static String orderByRecentRecycleSql(long cutoffMs) {
        return "ORDER BY (SELECT MAX(b.create_time) FROM chai_stock_bill_item i "
                + "INNER JOIN chai_stock_bill b ON b.id = i.bill_id "
                + "WHERE i.sku_id = chai_sku.id"
                + " AND b.bill_type = " + ChaiStockBillType.IN.getCode()
                + " AND b.reason = " + ChaiStockReason.RECYCLE.getCode()
                + " AND b.status IN (" + ChaiStockBillStatus.effectiveCodesCsv() + ")"
                + " AND b.create_time >= " + cutoffMs
                + ") DESC, id DESC";
    }

    private Long resolveBrandIdExact(String keyword) {
        return chaiBrandService.resolveOnlineIdByNameExact(keyword);
    }

    private Map<Long, String> loadBrandNameMap(List<ChaiSku> records) {
        List<Long> ids = records.stream()
                .map(ChaiSku::getBrand)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        return chaiBrandService.mapNamesByIds(ids);
    }

    private Map<Long, String> loadExpirationNameMap(List<ChaiSku> records) {
        List<Long> ids = records.stream()
                .map(ChaiSku::getExpiration)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        return chaiExpirationService.mapNamesByIds(ids);
    }

    private Map<Long, ChaiStock> loadStockMap(List<ChaiSku> records) {
        if (CollectionUtils.isEmpty(records)) {
            return Collections.emptyMap();
        }
        List<Long> skuIds = records.stream().map(ChaiSku::getId).collect(Collectors.toList());
        Map<Long, ChaiStock> map = new HashMap<>();
        for (ChaiStock stock : chaiStockMapper.selectList(new LambdaQueryWrapper<ChaiStock>()
                .in(ChaiStock::getSkuId, skuIds))) {
            if (stock.getSkuId() != null) {
                map.put(stock.getSkuId(), stock);
            }
        }
        return map;
    }

    /**
     * 各 spuId 下「上架+未删+有货」SKU 数量；有 whId / 新回收 / 对外隐藏时与列表同一口径。
     */
    private Map<Long, Integer> loadSameSpuSaleCountMap(List<ChaiSku> records, Long whId,
                                                       boolean recycleRecent, long recycleCutoffMs,
                                                       boolean filterHideExternal) {
        Set<Long> spuIds = records.stream()
                .map(ChaiSku::getSpuId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));
        if (spuIds.isEmpty()) {
            return Collections.emptyMap();
        }
        LambdaQueryWrapper<ChaiSku> sameWrapper = new LambdaQueryWrapper<ChaiSku>()
                .select(ChaiSku::getId, ChaiSku::getSpuId)
                .in(ChaiSku::getSpuId, spuIds)
                .eq(ChaiSku::getStatus, ChaiStatus.ONLINE.getCode())
                .eq(ChaiSku::getDeleted, YesOrNo.NO.getCode())
                .inSql(ChaiSku::getId, stockInSql(whId));
        applyHideExternalFilter(sameWrapper, filterHideExternal);
        if (recycleRecent) {
            sameWrapper.inSql(ChaiSku::getId, recycleRecentSkuSql(recycleCutoffMs));
        }
        List<ChaiSku> sameList = chaiSkuMapper.selectList(sameWrapper);
        Map<Long, Integer> map = new HashMap<>();
        for (ChaiSku sku : sameList) {
            if (sku.getSpuId() == null) {
                continue;
            }
            map.merge(sku.getSpuId(), 1, Integer::sum);
        }
        return map;
    }

    private Map<Long, List<String>> loadWhShortNamesBySkuId(List<ChaiSku> records,
                                                            Map<Long, ChaiStock> stockMap) {
        List<WhLine> lines = loadPositiveWhLines(records, stockMap);
        if (lines.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, List<String>> map = new HashMap<>();
        for (WhLine line : lines) {
            map.computeIfAbsent(line.skuId, k -> new ArrayList<>()).add(line.shortName);
        }
        return map;
    }

    /** 仅收录非空 alias，不回退简称。 */
    private Map<Long, List<String>> loadWhAliasNamesBySkuId(List<ChaiSku> records,
                                                            Map<Long, ChaiStock> stockMap) {
        List<WhLine> lines = loadPositiveWhLines(records, stockMap);
        if (lines.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, List<String>> map = new HashMap<>();
        for (WhLine line : lines) {
            if (!StringUtils.hasText(line.alias)) {
                continue;
            }
            map.computeIfAbsent(line.skuId, k -> new ArrayList<>()).add(line.alias);
        }
        return map;
    }

    private Map<Long, List<ChaiSkuSaleWhStockVO>> loadWarehouseStocksBySkuId(List<ChaiSku> records,
                                                                            Map<Long, ChaiStock> stockMap) {
        List<WhLine> lines = loadPositiveWhLines(records, stockMap);
        if (lines.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<Long, List<ChaiSkuSaleWhStockVO>> map = new HashMap<>();
        for (WhLine line : lines) {
            ChaiSkuSaleWhStockVO vo = new ChaiSkuSaleWhStockVO();
            vo.setWhId(line.whId);
            vo.setShortName(line.shortName);
            vo.setAlias(line.alias == null ? "" : line.alias);
            vo.setQty(line.qty);
            vo.setQtyNoBag(line.qtyNoBag);
            vo.setQtyDamaged(line.qtyDamaged);
            vo.setQtyDamagedNoBag(line.qtyDamagedNoBag);
            map.computeIfAbsent(line.skuId, k -> new ArrayList<>()).add(vo);
        }
        return map;
    }

    /**
     * 当前页 SKU 的有货分仓行，按仓库 orderNum 降序、whId 升序。
     */
    private List<WhLine> loadPositiveWhLines(List<ChaiSku> records, Map<Long, ChaiStock> stockMap) {
        if (CollectionUtils.isEmpty(records) || stockMap.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, Long> stockIdToSkuId = new HashMap<>();
        for (ChaiSku sku : records) {
            ChaiStock stock = stockMap.get(sku.getId());
            if (stock != null && stock.getId() != null) {
                stockIdToSkuId.put(stock.getId(), sku.getId());
            }
        }
        if (stockIdToSkuId.isEmpty()) {
            return Collections.emptyList();
        }
        List<ChaiStockWh> whRows = chaiStockWhMapper.selectList(new LambdaQueryWrapper<ChaiStockWh>()
                .in(ChaiStockWh::getStockId, stockIdToSkuId.keySet())
                .gt(ChaiStockWh::getQty, 0));
        if (CollectionUtils.isEmpty(whRows)) {
            return Collections.emptyList();
        }
        Set<Long> whIds = whRows.stream()
                .map(ChaiStockWh::getWhId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));
        if (whIds.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, ChaiWarehouse> whMap = chaiWarehouseQueryService.mapByIds(whIds);

        List<WhLine> lines = new ArrayList<>();
        for (ChaiStockWh row : whRows) {
            Long skuId = stockIdToSkuId.get(row.getStockId());
            ChaiWarehouse wh = row.getWhId() == null ? null : whMap.get(row.getWhId());
            if (skuId == null || wh == null || !StringUtils.hasText(wh.getShortName())) {
                continue;
            }
            WhLine line = new WhLine();
            line.skuId = skuId;
            line.whId = wh.getId();
            line.shortName = wh.getShortName();
            line.alias = wh.getAlias() == null ? "" : wh.getAlias().trim();
            line.qty = row.getQty() == null ? 0 : row.getQty();
            line.qtyNoBag = row.getQtyNoBag() == null ? 0 : row.getQtyNoBag();
            line.qtyDamaged = row.getQtyDamaged() == null ? 0 : row.getQtyDamaged();
            line.qtyDamagedNoBag = row.getQtyDamagedNoBag() == null ? 0 : row.getQtyDamagedNoBag();
            line.orderNum = wh.getOrderNum() == null ? 0 : wh.getOrderNum();
            lines.add(line);
        }
        lines.sort(Comparator
                .comparingInt((WhLine l) -> l.orderNum).reversed()
                .thenComparing(l -> l.whId, Comparator.nullsLast(Long::compareTo)));
        return lines;
    }

    private ChaiSkuSaleItemVO toSaleVo(ChaiSku sku,
                                       Map<Long, String> brandNameMap,
                                       Map<Long, String> expirationNameMap,
                                       Map<Long, ChaiStock> stockMap,
                                       Map<Long, Integer> sameSpuCountMap) {
        String brandName = sku.getBrand() == null ? null : brandNameMap.get(sku.getBrand());
        String title;
        if (StringUtils.hasText(brandName) && StringUtils.hasText(sku.getName())) {
            title = brandName + " · " + sku.getName();
        } else if (StringUtils.hasText(sku.getName())) {
            title = sku.getName();
        } else {
            title = brandName != null ? brandName : "未命名";
        }

        ChaiStock stock = stockMap.get(sku.getId());
        int totalQty = stock != null && stock.getTotalQty() != null ? stock.getTotalQty() : 0;
        int qtyNoBag = stock != null && stock.getQtyNoBag() != null ? stock.getQtyNoBag() : 0;
        int qtyDamaged = stock != null && stock.getQtyDamaged() != null ? stock.getQtyDamaged() : 0;
        int qtyDamagedNoBag = stock != null && stock.getQtyDamagedNoBag() != null ? stock.getQtyDamagedNoBag() : 0;

        ChaiSkuSaleItemVO vo = new ChaiSkuSaleItemVO();
        vo.setId(sku.getId());
        vo.setSpuId(sku.getSpuId());
        vo.setSkuCode(sku.getSkuCode());
        vo.setTitle(title);
        vo.setName(sku.getName());
        vo.setBrandName(brandName);
        if (sku.getGrade() != null) {
            vo.setGradeName(DictUtils.keyValue(ChaiConstant.DICT_GRADE, String.valueOf(sku.getGrade())));
        }
        vo.setSpecShow(ChaiSpecUtil.toShow(sku.getSpec()));
        vo.setProdBatchShow(formatProdBatch(sku.getYear(), sku.getProdBatch()));
        if (sku.getExpiration() != null) {
            vo.setExpirationName(expirationNameMap.get(sku.getExpiration()));
        }
        vo.setHideExternal(sku.getHideExternal() != null ? sku.getHideExternal() : 0);
        vo.setCoreFlag(sku.getCoreFlag() != null ? sku.getCoreFlag() : 0);
        vo.setTastingFlag(sku.getTastingFlag() != null ? sku.getTastingFlag() : 0);
        vo.setOfficialPrice(sku.getOfficialPrice());
        vo.setSalePrice(sku.getSalePrice());
        vo.setOfficialPriceShow(ChaiPriceUtil.formatOfficialPrice(sku.getNonSale(), sku.getOfficialPrice()));
        vo.setSalePriceShow(ChaiPriceUtil.formatSaleWithDiscount(
                sku.getNonSale(), sku.getSalePrice(), sku.getOfficialPrice()));
        vo.setDiscountShow(ChaiPriceUtil.formatDiscountShow(
                sku.getNonSale(), sku.getSalePrice(), sku.getOfficialPrice()));
        vo.setTotalQty(totalQty);
        vo.setQtyNoBag(qtyNoBag);
        vo.setQtyDamaged(qtyDamaged);
        vo.setQtyDamagedNoBag(qtyDamagedNoBag);
        if (sku.getSpuId() != null) {
            vo.setSameSpuSaleCount(sameSpuCountMap.getOrDefault(sku.getSpuId(), 1));
        }
        List<String> images = ChaiUrlListUtil.parseUrlList(sku.getShowImageUrls());
        vo.setImageUrls(images);
        vo.setCoverImage(images.isEmpty() ? null : images.get(0));
        return vo;
    }

    private String formatProdBatch(Integer year, Integer prodBatch) {
        if (year == null && prodBatch == null) {
            return null;
        }
        String batchName = prodBatch == null ? null
                : DictUtils.keyValue(ChaiConstant.DICT_PROD_BATCH, String.valueOf(prodBatch));
        if (year != null && StringUtils.hasText(batchName)) {
            return year + "年" + batchName;
        }
        if (year != null) {
            return year + "年";
        }
        return batchName;
    }

    private static final class WhLine {
        private Long skuId;
        private Long whId;
        private String shortName;
        private String alias;
        private int qty;
        private int qtyNoBag;
        private int qtyDamaged;
        private int qtyDamagedNoBag;
        private int orderNum;
    }
}
