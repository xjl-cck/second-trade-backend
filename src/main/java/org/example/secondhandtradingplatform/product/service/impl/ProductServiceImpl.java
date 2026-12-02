package org.example.secondhandtradingplatform.product.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.example.secondhandtradingplatform.category.entity.Category;
import org.example.secondhandtradingplatform.category.mapper.CategoryMapper;
import org.example.secondhandtradingplatform.common.cache.RedisCacheService;
import org.example.secondhandtradingplatform.common.exception.BizException;
import org.example.secondhandtradingplatform.common.exception.ErrorCode;
import org.example.secondhandtradingplatform.product.dto.ProductCreateRequest;
import org.example.secondhandtradingplatform.product.dto.ProductImageResponse;
import org.example.secondhandtradingplatform.product.dto.ProductPageCache;
import org.example.secondhandtradingplatform.product.dto.ProductQueryRequest;
import org.example.secondhandtradingplatform.product.dto.ProductResponse;
import org.example.secondhandtradingplatform.product.dto.ProductUpdateRequest;
import org.example.secondhandtradingplatform.product.entity.Product;
import org.example.secondhandtradingplatform.product.entity.ProductImage;
import org.example.secondhandtradingplatform.product.mapper.ProductImageMapper;
import org.example.secondhandtradingplatform.product.mapper.ProductMapper;
import org.example.secondhandtradingplatform.product.service.ProductService;
import org.example.secondhandtradingplatform.order.service.impl.OrderStockRedisService;
import org.example.secondhandtradingplatform.security.UserContext;
import org.example.secondhandtradingplatform.user.entity.SysUser;
import org.example.secondhandtradingplatform.user.mapper.SysUserMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.net.URLEncoder;
import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.UUID;
import java.util.concurrent.Executor;

@Service
public class ProductServiceImpl implements ProductService {

    private static final Logger log = LoggerFactory.getLogger(ProductServiceImpl.class);

    private static final int STATUS_ENABLED = 1;
    private static final int ADMIN_ROLE = 1;
    private static final int PRODUCT_DRAFT = 0;
    private static final int PRODUCT_PENDING = 1;
    private static final int PRODUCT_ON_SALE = 2;
    private static final int PRODUCT_OFF_SALE = 3;
    private static final int PRODUCT_SOLD = 4;
    private static final int DELIVERY_BY_SELLER = 2;
    private static final int YES = 1;
    private static final int NO = 0;
    private static final String PRODUCT_DETAIL_CACHE_PREFIX = "product:detail:";
    private static final String PRODUCT_MISSING_CACHE_PREFIX = "product:detail:missing:";
    private static final String PRODUCT_BROWSE_COUNT_PREFIX = "product:browse:count:";
    private static final String PRODUCT_HOT_CACHE_PREFIX = "product:hot:";

    private final ProductMapper productMapper;
    private final ProductImageMapper productImageMapper;
    private final CategoryMapper categoryMapper;
    private final SysUserMapper sysUserMapper;
    private final Path uploadDir;
    private final OssStorageService ossStorageService;
    private final RedisCacheService redisCacheService;
    private final Duration cacheTtl;
    private final Duration missingCacheTtl;
    private final Duration hotCacheTtl;
    private final Duration hotCachePhysicalTtl;
    private final Executor applicationTaskExecutor;
    private final ProductSearchIndex productSearchIndex;
    private final OrderStockRedisService orderStockRedisService;

    public ProductServiceImpl(ProductMapper productMapper,
                              ProductImageMapper productImageMapper,
                              CategoryMapper categoryMapper,
                              SysUserMapper sysUserMapper,
                              ObjectProvider<OssStorageService> ossStorageServiceProvider,
                              RedisCacheService redisCacheService,
                              ProductSearchIndex productSearchIndex,
                              OrderStockRedisService orderStockRedisService,
                              @Qualifier("applicationTaskExecutor") Executor applicationTaskExecutor,
                              @Value("${app.cache.product-detail-ttl-seconds:300}") long cacheTtlSeconds,
                              @Value("${app.cache.product-missing-ttl-seconds:30}") long missingCacheTtlSeconds,
                              @Value("${app.cache.hot-product-ttl-seconds:60}") long hotCacheTtlSeconds,
                              @Value("${app.cache.hot-product-physical-ttl-seconds:86400}") long hotCachePhysicalTtlSeconds,
                              @Value("${app.upload.path:uploads}") String uploadPath) {
        this.productMapper = productMapper;
        this.productImageMapper = productImageMapper;
        this.categoryMapper = categoryMapper;
        this.sysUserMapper = sysUserMapper;
        this.uploadDir = Path.of(uploadPath).toAbsolutePath().normalize();
        this.ossStorageService = ossStorageServiceProvider.getIfAvailable();
        this.redisCacheService = redisCacheService;
        this.productSearchIndex = productSearchIndex;
        this.orderStockRedisService = orderStockRedisService;
        this.applicationTaskExecutor = applicationTaskExecutor;
        this.cacheTtl = Duration.ofSeconds(cacheTtlSeconds);
        this.missingCacheTtl = Duration.ofSeconds(missingCacheTtlSeconds);
        this.hotCacheTtl = Duration.ofSeconds(hotCacheTtlSeconds);
        this.hotCachePhysicalTtl = Duration.ofSeconds(hotCachePhysicalTtlSeconds);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProductResponse publish(ProductCreateRequest request) {
        Long userId = requireLoginUserId();
        validateCategory(request.getCategoryId());
        if (!Boolean.TRUE.equals(request.getDraft())) {
            validateTradeLocation(defaultInt(request.getDeliveryMethod(), 0), request.getLocation());
        }

        Product product = new Product();
        product.setSellerId(userId);
        product.setCategoryId(request.getCategoryId());
        product.setTitle(request.getTitle().trim());
        product.setPrice(request.getPrice());
        product.setStock(defaultInt(request.getStock(), 1));
        product.setOriginalPrice(request.getOriginalPrice());
        product.setDescription(trimToNull(request.getDescription()));
        product.setCoverImage(trimToNull(request.getCoverImage()));
        product.setExchangeType(defaultInt(request.getExchangeType(), 0));
        product.setDeliveryMethod(defaultInt(request.getDeliveryMethod(), 0));
        product.setLocation(trimToNull(request.getLocation()));
        product.setStatus(Boolean.TRUE.equals(request.getDraft()) ? PRODUCT_DRAFT : PRODUCT_PENDING);
        product.setBrowseCount(0);
        product.setFavoriteCount(0);
        product.setContactPhone(trimToNull(request.getContactPhone()));
        // 发布时间在审核通过时再写，草稿/待审核商品不算已发布
        product.setPublishedTime(null);
        product.setIsDeleted(0);
        productMapper.insert(product);
        Long newProductId = product.getId();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    redisCacheService.delete(PRODUCT_MISSING_CACHE_PREFIX + newProductId);
                }
            });
        } else {
            redisCacheService.delete(PRODUCT_MISSING_CACHE_PREFIX + newProductId);
        }
        // 草稿和待审核商品不写搜索索引，避免未过审商品被搜到
        evictHotCache();
        return buildResponse(product, false);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProductResponse update(Long productId, ProductUpdateRequest request) {
        Product product = getOwnedProduct(productId);
        if (Integer.valueOf(PRODUCT_SOLD).equals(product.getStatus())) {
            throw new BizException(ErrorCode.BUSINESS_ERROR, "已售出的商品不能编辑");
        }
        if (request.getCategoryId() != null) {
            validateCategory(request.getCategoryId());
            product.setCategoryId(request.getCategoryId());
        }
        if (StringUtils.hasText(request.getTitle())) {
            product.setTitle(request.getTitle().trim());
        }
        if (request.getPrice() != null) {
            product.setPrice(request.getPrice());
        }
        if (request.getStock() != null) {
            product.setStock(request.getStock());
        }
        if (request.getOriginalPrice() != null) {
            product.setOriginalPrice(request.getOriginalPrice());
        }
        if (request.getDescription() != null) {
            product.setDescription(trimToNull(request.getDescription()));
        }
        if (request.getCoverImage() != null) {
            product.setCoverImage(trimToNull(request.getCoverImage()));
        }
        if (request.getExchangeType() != null) {
            product.setExchangeType(request.getExchangeType());
        }
        if (request.getDeliveryMethod() != null) {
            product.setDeliveryMethod(request.getDeliveryMethod());
        }
        if (request.getLocation() != null) {
            product.setLocation(trimToNull(request.getLocation()));
        }
        if (request.getContactPhone() != null) {
            product.setContactPhone(trimToNull(request.getContactPhone()));
        }
        validateTradeLocation(defaultInt(product.getDeliveryMethod(), 0), product.getLocation());
        productMapper.updateById(product);
        if (request.getStock() != null) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    orderStockRedisService.invalidate(productId);
                }
            });
        }
        productSearchIndex.index(product);
        evictDetailCache(productId);
        evictHotCache();
        return buildResponse(product, true);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void submitForReview(Long productId) {
        Product product = getOwnedProduct(productId);
        Integer status = product.getStatus();
        if (Integer.valueOf(PRODUCT_ON_SALE).equals(status)) {
            throw new BizException(ErrorCode.BUSINESS_ERROR, "商品已上架，无需重复提交审核");
        }
        if (Integer.valueOf(PRODUCT_PENDING).equals(status)) {
            throw new BizException(ErrorCode.BUSINESS_ERROR, "商品正在审核中，请等待管理员处理");
        }
        if (Integer.valueOf(PRODUCT_SOLD).equals(status)) {
            throw new BizException(ErrorCode.BUSINESS_ERROR, "已售出的商品不能提交审核");
        }
        if (!StringUtils.hasText(product.getContactPhone())) {
            throw new BizException(ErrorCode.PARAM_ERROR, "请填写联系电话后再提交审核");
        }
        if (!StringUtils.hasText(product.getDescription())) {
            throw new BizException(ErrorCode.PARAM_ERROR, "请填写商品描述后再提交审核");
        }
        product.setStatus(PRODUCT_PENDING);
        product.setAuditReason(null);
        productMapper.updateById(product);
        evictDetailCache(productId);
        evictHotCache();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void takeOffSale(Long productId) {
        Product product = getOwnedProduct(productId);
        if (Integer.valueOf(PRODUCT_SOLD).equals(product.getStatus())) {
            throw new BizException(ErrorCode.BUSINESS_ERROR, "已售出的商品不能下架");
        }
        if (Integer.valueOf(PRODUCT_PENDING).equals(product.getStatus())) {
            throw new BizException(ErrorCode.BUSINESS_ERROR, "审核中的商品不能下架，可等待审核结果");
        }
        product.setStatus(PRODUCT_OFF_SALE);
        productMapper.updateById(product);
        productSearchIndex.delete(productId);
        evictDetailCache(productId);
        evictHotCache();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProductResponse getDetail(Long productId) {
        if (productId == null || productId <= 0) {
            throw new BizException(ErrorCode.PARAM_ERROR, "商品 ID 必须为正数");
        }
        String cacheKey = productDetailCacheKey(productId);
        ProductResponse cached = redisCacheService.get(cacheKey, ProductResponse.class);
        if (cached != null) {
            ensureViewable(cached.getSellerId(), cached.getStatus());
            recordBrowse(productId);
            cached.setBrowseCount(defaultInt(cached.getBrowseCount(), 0)
                    + (int) redisCacheService.getLong(browseCountKey(productId)));
            return maskContact(cached);
        }
        String missingKey = PRODUCT_MISSING_CACHE_PREFIX + productId;
        if (redisCacheService.get(missingKey, String.class) != null) {
            throw new BizException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        Product product = productMapper.selectById(productId);
        if (product == null) {
            redisCacheService.set(missingKey, "1", missingCacheTtl);
            throw new BizException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        ensureViewable(product.getSellerId(), product.getStatus());
        ProductResponse response = buildResponse(product, true);
        redisCacheService.set(cacheKey, response, cacheTtl);
        recordBrowse(productId);
        response.setBrowseCount(defaultInt(product.getBrowseCount(), 0)
                + (int) redisCacheService.getLong(browseCountKey(productId)));
        return maskContact(response);
    }

    @Override
    public Page<ProductResponse> page(ProductQueryRequest request) {
        if (request.getMinPrice() != null && request.getMaxPrice() != null
                && request.getMinPrice().compareTo(request.getMaxPrice()) > 0) {
            throw new BizException(ErrorCode.PARAM_ERROR, "最低价格不能高于最高价格");
        }
        int pageNo = normalizePageNo(request.getPageNo());
        int pageSize = normalizePageSize(request.getPageSize());
        // 先做权限判定并确定实际状态，再走缓存：否则管理员/卖家缓存过的待审核页可能被匿名请求命中
        Integer status = resolveQueryStatus(request);
        boolean hotSort = "hot".equalsIgnoreCase(request.getSortType());
        String hotCacheKey = hotSort ? hotCacheKey(request, status, pageNo, pageSize) : null;
        if (hotSort) {
            ProductPageCache cached = redisCacheService.get(hotCacheKey, ProductPageCache.class);
            if (cached != null) {
                if (cached.isLogicalExpired()) {
                    rebuildHotCacheAsync(request, status, pageNo, pageSize, hotCacheKey);
                }
                return maskContacts(cached.toPage());
            }
        }
        Page<ProductResponse> responsePage = loadPageFromDatabase(request, status, pageNo, pageSize);
        if (hotSort) {
            cacheHotPage(hotCacheKey, responsePage);
        }
        return maskContacts(responsePage);
    }

    private Page<ProductResponse> loadPageFromDatabase(ProductQueryRequest request, Integer status, int pageNo, int pageSize) {
        ProductSearchIndex.SearchResult searchResult = productSearchIndex.search(request.getKeyword());
        List<Long> searchIds = null;
        if (searchResult != null) {
            if (searchResult.ids().isEmpty()) {
                return emptyPage(pageNo, pageSize);
            }
            if (searchResult.truncated()) {
                // 召回被上限截断时，只拿这批 ID 分页会丢结果，退回数据库模糊匹配保证完整
                log.warn("Keyword recall truncated: total={}, returned={}, fallback to database LIKE",
                        searchResult.total(), searchResult.ids().size());
            } else {
                searchIds = searchResult.ids();
            }
        }
        LambdaQueryWrapper<Product> query = Wrappers.lambdaQuery(Product.class)
                .eq(request.getSellerId() != null, Product::getSellerId, request.getSellerId())
                .eq(status != null, Product::getStatus, status);

        if (searchIds != null) {
            query.in(Product::getId, searchIds);
        } else if (StringUtils.hasText(request.getKeyword())) {
            // 与 ES 的字段保持一致：标题、描述、交易地点
            String keyword = trimToNull(request.getKeyword());
            query.and(wrapper -> wrapper
                    .like(Product::getTitle, keyword)
                    .or().like(Product::getDescription, keyword)
                    .or().like(Product::getLocation, keyword));
        }

        if (request.getCategoryId() != null) {
            List<Long> categoryIds = resolveCategoryIds(request.getCategoryId());
            if (categoryIds.isEmpty()) {
                return emptyPage(pageNo, pageSize);
            }
            query.in(Product::getCategoryId, categoryIds);
        }
        if (request.getMinPrice() != null) {
            query.ge(Product::getPrice, request.getMinPrice());
        }
        if (request.getMaxPrice() != null) {
            query.le(Product::getPrice, request.getMaxPrice());
        }
        applySort(query, request.getSortType());
        Page<Product> productPage = productMapper.selectPage(Page.of(pageNo, pageSize), query);
        Page<ProductResponse> responsePage = Page.of(pageNo, pageSize, productPage.getTotal());
        if (productPage.getRecords().isEmpty()) {
            responsePage.setRecords(List.of());
            return responsePage;
        }
        Map<Long, SysUser> sellers = sysUserMapper.selectBatchIds(productPage.getRecords().stream()
                        .map(Product::getSellerId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList())
                .stream()
                .collect(Collectors.toMap(SysUser::getId, Function.identity()));
        List<ProductResponse> records = productPage.getRecords().stream()
                .map(product -> buildResponse(product, false, sellers.get(product.getSellerId())))
                .toList();
        responsePage.setRecords(records);
        return responsePage;
    }

    /**
     * 状态过滤的可见性规则：
     * <ul>
     *     <li>查询自己发布的商品（sellerId = 当前用户）或管理员：可按任意状态查询，不传 status 表示全部；</li>
     *     <li>其他人：不传 status 只看上架商品，显式传状态时只允许“上架 / 已售出”，
     *         查草稿、待审核、已下架一律拒绝，避免翻出别人未公开的商品。</li>
     * </ul>
     */
    private Integer resolveQueryStatus(ProductQueryRequest request) {
        Integer requested = request.getStatus();
        Long requesterId = UserContext.getUserId();
        if (requesterId != null && requesterId.equals(request.getSellerId())) {
            // 查自己：status 为空表示全部（我的商品列表）
            return requested;
        }
        if (requested == null) {
            return PRODUCT_ON_SALE;
        }
        if (Integer.valueOf(PRODUCT_ON_SALE).equals(requested) || Integer.valueOf(PRODUCT_SOLD).equals(requested)) {
            return requested;
        }
        // 只有管理员可以按草稿/待审核/已下架做全站筛选
        if (isAdmin(requesterId)) {
            return requested;
        }
        throw new BizException(ErrorCode.FORBIDDEN, "只能查询自己发布的商品状态");
    }

    private boolean isAdmin(Long requesterId) {
        if (requesterId == null) {
            return false;
        }
        SysUser viewer = sysUserMapper.selectById(requesterId);
        return viewer != null && Integer.valueOf(ADMIN_ROLE).equals(viewer.getRole());
    }

    private void cacheHotPage(String hotCacheKey, Page<ProductResponse> responsePage) {
        ProductPageCache cache = ProductPageCache.from(
                responsePage,
                System.currentTimeMillis() + hotCacheTtl.toMillis()
        );
        redisCacheService.set(hotCacheKey, cache, hotCachePhysicalTtl);
    }

    private void rebuildHotCacheAsync(ProductQueryRequest request, Integer status, int pageNo, int pageSize,
                                      String hotCacheKey) {
        String lockKey = hotCacheKey + ":rebuild";
        String lockToken = redisCacheService.tryLock(lockKey, Duration.ofSeconds(30));
        if (lockToken == null) {
            return;
        }
        try {
            applicationTaskExecutor.execute(() -> {
                try {
                    cacheHotPage(hotCacheKey, loadPageFromDatabase(request, status, pageNo, pageSize));
                } catch (RuntimeException exception) {
                    log.warn("Async hot product cache rebuild failed, key={}", hotCacheKey, exception);
                } finally {
                    redisCacheService.unlock(lockKey, lockToken);
                }
            });
        } catch (RuntimeException exception) {
            redisCacheService.unlock(lockKey, lockToken);
            log.warn("Async hot product cache rebuild submission failed, key={}", hotCacheKey, exception);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProductImageResponse uploadImage(Long productId, MultipartFile file, Boolean cover, Integer sort) {
        // 锁住商品行，串行化同一商品的图片写入，避免并发上传出现两张封面
        Product product = getOwnedProductForUpdate(productId);
        Long imageCount = productImageMapper.selectCount(Wrappers.<ProductImage>lambdaQuery()
                .eq(ProductImage::getProductId, productId));
        if (imageCount != null && imageCount >= ImageFileRules.MAX_IMAGES_PER_PRODUCT) {
            throw new BizException(ErrorCode.BUSINESS_ERROR,
                    "每个商品最多上传 " + ImageFileRules.MAX_IMAGES_PER_PRODUCT + " 张图片");
        }
        String url = saveFile(file);
        boolean coverImage = Boolean.TRUE.equals(cover) || !StringUtils.hasText(product.getCoverImage());
        if (coverImage) {
            clearCoverFlag(productId);
        }
        ProductImage image = new ProductImage();
        image.setProductId(productId);
        image.setUrl(url);
        image.setIsCover(coverImage ? YES : NO);
        image.setSort(defaultInt(sort, 0));
        image.setIsDeleted(0);
        productImageMapper.insert(image);
        if (coverImage) {
            updateProductCover(productId, url);
        }
        evictDetailCache(productId);
        evictHotCache();
        return ProductImageResponse.from(image);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ProductImageResponse setCover(Long productId, Long imageId) {
        getOwnedProductForUpdate(productId);
        ProductImage image = getProductImage(productId, imageId);
        clearCoverFlag(productId);
        image.setIsCover(YES);
        productImageMapper.updateById(image);
        updateProductCover(productId, image.getUrl());
        evictDetailCache(productId);
        evictHotCache();
        return ProductImageResponse.from(image);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reorderImages(Long productId, List<Long> imageIds) {
        getOwnedProductForUpdate(productId);
        List<ProductImage> images = productImageMapper.selectList(Wrappers.<ProductImage>lambdaQuery()
                .eq(ProductImage::getProductId, productId));
        if (imageIds == null || imageIds.isEmpty() || imageIds.size() != images.size()
                || new HashSet<>(imageIds).size() != imageIds.size()) {
            throw new BizException(ErrorCode.PARAM_ERROR, "图片顺序必须覆盖该商品的全部图片");
        }
        Map<Long, ProductImage> imageMap = images.stream()
                .collect(Collectors.toMap(ProductImage::getId, Function.identity()));
        if (!imageMap.keySet().equals(new HashSet<>(imageIds))) {
            throw new BizException(ErrorCode.PARAM_ERROR, "图片顺序中包含不属于该商品的图片");
        }
        int sort = 0;
        for (Long imageId : imageIds) {
            ProductImage image = imageMap.get(imageId);
            image.setSort(sort++);
            productImageMapper.updateById(image);
        }
        evictDetailCache(productId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteImage(Long productId, Long imageId) {
        getOwnedProductForUpdate(productId);
        ProductImage image = getProductImage(productId, imageId);
        boolean wasCover = Integer.valueOf(YES).equals(image.getIsCover());
        // 先清掉封面标记再逻辑删除，否则已删除的行仍会占住“每商品唯一封面”的位置
        if (wasCover) {
            image.setIsCover(NO);
            productImageMapper.updateById(image);
        }
        productImageMapper.deleteById(imageId);
        if (wasCover) {
            ProductImage next = productImageMapper.selectList(Wrappers.<ProductImage>lambdaQuery()
                            .eq(ProductImage::getProductId, productId)
                            .orderByAsc(ProductImage::getSort)
                            .orderByAsc(ProductImage::getId))
                    .stream()
                    .findFirst()
                    .orElse(null);
            if (next != null) {
                next.setIsCover(YES);
                productImageMapper.updateById(next);
                updateProductCover(productId, next.getUrl());
            } else {
                updateProductCover(productId, null);
            }
        }
        removeStoredFile(image.getUrl());
        evictDetailCache(productId);
        evictHotCache();
    }

    private ProductImage getProductImage(Long productId, Long imageId) {
        ProductImage image = productImageMapper.selectById(imageId);
        if (image == null || !productId.equals(image.getProductId())) {
            throw new BizException(ErrorCode.NOT_FOUND, "图片不存在");
        }
        return image;
    }

    private void clearCoverFlag(Long productId) {
        productImageMapper.update(null, Wrappers.<ProductImage>lambdaUpdate()
                .set(ProductImage::getIsCover, NO)
                .eq(ProductImage::getProductId, productId)
                .eq(ProductImage::getIsCover, YES));
    }

    private void updateProductCover(Long productId, String url) {
        productMapper.update(null, Wrappers.<Product>lambdaUpdate()
                .set(Product::getCoverImage, url)
                .eq(Product::getId, productId));
    }

    private void removeStoredFile(String url) {
        if (!StringUtils.hasText(url)) {
            return;
        }
        try {
            if (url.startsWith("/uploads/")) {
                String fileName = url.substring("/uploads/".length());
                if (fileName.isBlank() || fileName.contains("/") || fileName.contains("..")) {
                    return;
                }
                Files.deleteIfExists(uploadDir.resolve(fileName));
                return;
            }
            if (ossStorageService != null) {
                ossStorageService.deleteByUrl(url);
            }
        } catch (IOException | RuntimeException exception) {
            log.warn("Delete stored image failed. url={}", url, exception);
        }
    }

    private Product getOwnedProductForUpdate(Long productId) {
        Long userId = requireLoginUserId();
        Product product = productMapper.selectByIdForUpdate(productId);
        if (product == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        if (!userId.equals(product.getSellerId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "只能操作自己发布的商品");
        }
        return product;
    }

    private Product getOwnedProduct(Long productId) {
        Long userId = requireLoginUserId();
        Product product = productMapper.selectById(productId);
        if (product == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "商品不存在");
        }
        if (!userId.equals(product.getSellerId())) {
            throw new BizException(ErrorCode.FORBIDDEN, "只能操作自己发布的商品");
        }
        return product;
    }

    private Long requireLoginUserId() {
        Long userId = UserContext.getUserId();
        if (userId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }

    private void validateCategory(Long categoryId) {
        Category category = categoryMapper.selectById(categoryId);
        if (category == null || !Integer.valueOf(STATUS_ENABLED).equals(category.getStatus())) {
            throw new BizException(ErrorCode.PARAM_ERROR, "商品分类不存在或已禁用");
        }
    }

    private void validateTradeLocation(Integer deliveryMethod, String location) {
        if (!Integer.valueOf(DELIVERY_BY_SELLER).equals(deliveryMethod) && !StringUtils.hasText(location)) {
            throw new BizException(ErrorCode.PARAM_ERROR, "线下自提和当面交易需要填写交易地点");
        }
    }

    /**
     * 草稿和待审核商品只有卖家本人和管理员能查看，其他人即使拿到 ID 也按“不存在”处理。
     */
    private void ensureViewable(Long sellerId, Integer status) {
        boolean hidden = Integer.valueOf(PRODUCT_DRAFT).equals(status)
                || Integer.valueOf(PRODUCT_PENDING).equals(status);
        if (!hidden) {
            return;
        }
        Long viewerId = UserContext.getUserId();
        if (viewerId == null) {
            throw new BizException(ErrorCode.NOT_FOUND, "商品不存在或尚未上架");
        }
        if (viewerId.equals(sellerId)) {
            return;
        }
        SysUser viewer = sysUserMapper.selectById(viewerId);
        if (viewer == null || !Integer.valueOf(ADMIN_ROLE).equals(viewer.getRole())) {
            throw new BizException(ErrorCode.NOT_FOUND, "商品不存在或尚未上架");
        }
    }

    /**
     * 联系方式只对登录用户可见，未登录访客一律抹掉。
     */
    private ProductResponse maskContact(ProductResponse response) {
        if (response != null && UserContext.getUserId() == null) {
            response.setContactPhone(null);
        }
        return response;
    }

    private Page<ProductResponse> maskContacts(Page<ProductResponse> page) {
        if (page != null && UserContext.getUserId() == null) {
            page.getRecords().forEach(item -> item.setContactPhone(null));
        }
        return page;
    }

    private List<Long> resolveCategoryIds(Long categoryId) {
        Category category = categoryMapper.selectById(categoryId);
        if (category == null || !Integer.valueOf(STATUS_ENABLED).equals(category.getStatus())) {
            return List.of();
        }
        List<Long> categoryIds = new ArrayList<>();
        categoryIds.add(categoryId);
        List<Category> children = categoryMapper.selectList(Wrappers.<Category>lambdaQuery()
                .eq(Category::getParentId, categoryId)
                .eq(Category::getStatus, STATUS_ENABLED)
                .orderByAsc(Category::getSort)
                .orderByAsc(Category::getId));
        for (Category child : children) {
            categoryIds.add(child.getId());
        }
        return categoryIds;
    }

    private void applySort(LambdaQueryWrapper<Product> query, String sortType) {
        if ("price_asc".equalsIgnoreCase(sortType)) {
            query.orderByAsc(Product::getPrice).orderByDesc(Product::getId);
            return;
        }
        if ("price_desc".equalsIgnoreCase(sortType)) {
            query.orderByDesc(Product::getPrice).orderByDesc(Product::getId);
            return;
        }
        if ("oldest".equalsIgnoreCase(sortType)) {
            query.orderByAsc(Product::getPublishedTime).orderByAsc(Product::getCreateTime).orderByAsc(Product::getId);
            return;
        }
        if ("hot".equalsIgnoreCase(sortType)) {
            query.orderByDesc(Product::getFavoriteCount)
                    .orderByDesc(Product::getBrowseCount)
                    .orderByDesc(Product::getPublishedTime)
                    .orderByDesc(Product::getCreateTime);
            return;
        }
        query.orderByDesc(Product::getPublishedTime)
                .orderByDesc(Product::getCreateTime);
    }

    private Page<ProductResponse> emptyPage(int pageNo, int pageSize) {
        Page<ProductResponse> responsePage = Page.of(pageNo, pageSize, 0);
        responsePage.setRecords(List.of());
        return responsePage;
    }

    private ProductResponse buildResponse(Product product, boolean withImages) {
        return buildResponse(product, withImages, sysUserMapper.selectById(product.getSellerId()));
    }

    private ProductResponse buildResponse(Product product, boolean withImages, SysUser seller) {
        ProductResponse response = ProductResponse.from(product);
        if (seller != null) {
            response.setSellerNickname(seller.getNickname());
            response.setSellerAvatar(seller.getAvatar());
        }
        if (withImages) {
            List<ProductImageResponse> images = productImageMapper.selectList(Wrappers.<ProductImage>lambdaQuery()
                            .eq(ProductImage::getProductId, product.getId())
                            .orderByDesc(ProductImage::getIsCover)
                            .orderByAsc(ProductImage::getSort)
                            .orderByAsc(ProductImage::getId))
                    .stream()
                    .map(ProductImageResponse::from)
                    .toList();
            response.setImages(images);
        }
        return response;
    }

    private String saveFile(MultipartFile file) {
        ImageFileRules.verifySize(file);
        String suffix = ImageFileRules.resolveSuffix(file);
        ImageFileRules.verifyContent(file, suffix);
        if (ossStorageService != null) {
            return ossStorageService.upload(file, suffix);
        }
        try {
            Files.createDirectories(uploadDir);
            String fileName = UUID.randomUUID() + suffix;
            Files.copy(file.getInputStream(), uploadDir.resolve(fileName));
            return "/uploads/" + fileName;
        } catch (IOException exception) {
            log.error("Save uploaded image failed. uploadDir={}", uploadDir, exception);
            throw new BizException(ErrorCode.SYSTEM_ERROR, "图片保存失败");
        }
    }

    private void evictDetailCache(Long productId) {
        redisCacheService.delete(productDetailCacheKey(productId));
    }

    private void evictHotCache() {
        redisCacheService.deleteByPattern(PRODUCT_HOT_CACHE_PREFIX + "*");
    }

    private String hotCacheKey(ProductQueryRequest request, Integer status, int pageNo, int pageSize) {
        return PRODUCT_HOT_CACHE_PREFIX
                + pageNo + ":" + pageSize
                + ":" + value(request.getCategoryId())
                + ":" + value(status)
                + ":" + value(request.getSellerId())
                + ":" + value(request.getMinPrice())
                + ":" + value(request.getMaxPrice())
                + ":" + encode(request.getKeyword());
    }

    private String value(Object value) {
        return value == null ? "-" : value.toString();
    }

    private String encode(String value) {
        if (!StringUtils.hasText(value)) {
            return "-";
        }
        try {
            return URLEncoder.encode(value.trim(), StandardCharsets.UTF_8);
        } catch (RuntimeException exception) {
            return "-";
        }
    }

    private void recordBrowse(Long productId) {
        redisCacheService.increment(browseCountKey(productId));
    }

    private String productDetailCacheKey(Long productId) {
        return PRODUCT_DETAIL_CACHE_PREFIX + productId;
    }

    private String browseCountKey(Long productId) {
        return PRODUCT_BROWSE_COUNT_PREFIX + productId;
    }

    private int normalizePageNo(Integer pageNo) {
        return pageNo == null || pageNo < 1 ? 1 : pageNo;
    }

    private int normalizePageSize(Integer pageSize) {
        if (pageSize == null || pageSize < 1) {
            return 10;
        }
        return Math.min(pageSize, 50);
    }

    private int defaultInt(Integer value, int defaultValue) {
        return value == null ? defaultValue : value;
    }

    private String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }
}
