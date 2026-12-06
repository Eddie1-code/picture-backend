package com.xcw.picturebackend.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.xcw.picturebackend.api.aliyunai.model.AliYunAiApi;
import com.xcw.picturebackend.api.aliyunai.model.CreateOutPaintingTaskRequest;
import com.xcw.picturebackend.api.aliyunai.model.CreateOutPaintingTaskResponse;
import com.xcw.picturebackend.exception.BusinessException;
import com.xcw.picturebackend.exception.ErrorCode;
import com.xcw.picturebackend.exception.ThrowUtils;
import com.xcw.picturebackend.manager.CosManager;
import com.xcw.picturebackend.manager.PictureCacheManager;
import com.xcw.picturebackend.manager.AiTaskTimeoutManager;
import com.xcw.picturebackend.manager.RateLimitManager;
import com.xcw.picturebackend.manager.upload.FilePictureUpload;
import com.xcw.picturebackend.manager.upload.PictureUploadTemplate;
import com.xcw.picturebackend.manager.upload.UrlPictureUpload;
import com.xcw.picturebackend.model.dto.file.UploadPictureResult;
import com.xcw.picturebackend.model.dto.picture.*;
import com.xcw.picturebackend.model.entity.Picture;
import com.xcw.picturebackend.model.entity.Space;
import com.xcw.picturebackend.model.entity.User;
import com.xcw.picturebackend.model.enums.PictureReviewStatusEnum;
import com.xcw.picturebackend.model.enums.TargetTypeEnum;
import com.xcw.picturebackend.service.LikeRecordService;
import com.xcw.picturebackend.service.FavoriteRecordService;
import com.xcw.picturebackend.model.vo.PictureBatchFetchCandidateVO;
import com.xcw.picturebackend.model.vo.PictureVO;
import com.xcw.picturebackend.model.vo.UserVO;
import com.xcw.picturebackend.service.NotifyService;
import com.xcw.picturebackend.service.PictureService;
import com.xcw.picturebackend.mapper.PictureMapper;
import com.xcw.picturebackend.service.SpaceService;
import com.xcw.picturebackend.service.UserService;
import com.xcw.picturebackend.service.VipMembershipService;
import com.xcw.picturebackend.utils.ColorSimilarUtils;
import com.xcw.picturebackend.utils.ColorTransformUtils;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import javax.annotation.Resource;
import javax.servlet.http.HttpServletRequest;
import java.awt.*;
import java.io.IOException;
import java.util.*;
import java.util.List;
import java.util.stream.Collectors;

/**
 * @author 20339
 * @description 针对表【picture(图片)】的数据库操作Service实现
 * @createDate 2025-08-10 13:27:02
 */
@Service
@Slf4j
public class PictureServiceImpl extends ServiceImpl<PictureMapper, Picture>
        implements PictureService {

    /**
     * 按色搜图最低相似度阈值（0~1）。
     * 数值越高，结果越严格。
     */
    private static final double COLOR_SEARCH_SIMILARITY_THRESHOLD = 0.70D;

//    @Resource
//    private FileManager fileManager;

    @Resource
    private UserService userService;

    @Resource
    private SpaceService spaceService;

    @Resource
    private FilePictureUpload filePictureUpload;

    @Resource
    private UrlPictureUpload urlPictureUpload;

    @Resource
    private PictureCacheManager pictureCacheManager;

    @Resource
    private TransactionTemplate transactionTemplate;

    @Resource
    private AliYunAiApi aliYunAiApi;

    @Autowired
    private CosManager cosManager;

    @Resource
    @org.springframework.context.annotation.Lazy
    private LikeRecordService likeRecordService;

    @Resource
    @org.springframework.context.annotation.Lazy
    private FavoriteRecordService favoriteRecordService;

    @Resource
    @org.springframework.context.annotation.Lazy
    private NotifyService notifyService;

    @Resource
    private RateLimitManager rateLimitManager;

    @Resource
    private AiTaskTimeoutManager aiTaskTimeoutManager;

    @Resource
    private VipMembershipService vipMembershipService;

    @Value("${aliYunAi.moderation.enabled:false}")
    private boolean moderationEnabled;

    @Value("${aliYunAi.moderation.auto-pass:false}")
    private boolean moderationAutoPass;


    /**
     * 上传图片
     *
     * @param inputSource          文件输入源，可以是 MultipartFile 或 String（URL）
     * @param pictureUploadRequest 上传请求参数
     * @param loginUser            当前登录用户
     * @return 图片信息
     */
    @Override
    public PictureVO uploadPicture(Object inputSource, PictureUploadRequest pictureUploadRequest, User loginUser) {
        // 校验参数
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NO_AUTH_ERROR);
        // 校验空间是否存在
        Long spaceId = pictureUploadRequest.getSpaceId();
        // 上传频率限制（仅公共图库，空间上传不限）
        if (spaceId == null && !userService.isAdmin(loginUser)) {
            // 有效会员（vip 且未过期）每天 200 张，其余 50 张
            boolean isVip = vipMembershipService.isVipActive(loginUser, new Date());
            int dailyLimit = isVip ? 200 : 50;
            if (!rateLimitManager.checkRateLimit(loginUser.getId(), "picture:upload:rate:", 1, 1)) {
                throw new BusinessException(ErrorCode.TOO_MANY_REQUEST, "上传过于频繁，请稍后再试");
            }
            if (!rateLimitManager.checkRateLimit(loginUser.getId(), "picture:upload:daily:", dailyLimit, 86400)) {
                throw new BusinessException(ErrorCode.TOO_MANY_REQUEST, "今日上传次数已达上限，请明天再试");
            }
        }
        if (spaceId != null) {
            Space space = spaceService.getById(spaceId);
            ThrowUtils.throwIf(space == null, ErrorCode.NOT_FOUND_ERROR, "空间不存在");
            // 仅本人(空间创建人）才能上传
            if (!space.getUserId().equals(loginUser.getId())) {
                throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "没有空间权限！");
            }
            // 校验空间额度
            if (space.getTotalCount() >= space.getMaxCount()) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "空间内图片数量已达上限！");
            }
            if (space.getTotalSize() >= space.getMaxSize()) {
                throw new BusinessException(ErrorCode.OPERATION_ERROR, "空间内图片大小已达上限！");
            }
        }

        // 用于判断是新增还是更新图片
        Long pictureId = null;
        if (pictureUploadRequest != null) {
            pictureId = pictureUploadRequest.getId();
        }
        // 如果是更新图片，需要校验图片是否存在
        if (pictureId != null) {
            Picture oldPicture = this.getById(pictureId);
            ThrowUtils.throwIf(oldPicture == null, ErrorCode.NOT_FOUND_ERROR, "图片不存在");
//            // 仅本人或管理员可编辑
//            if (!oldPicture.getUserId().equals(loginUser.getId()) && !userService.isAdmin(loginUser)) {
//                throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
//            }
            // 校验空间是否一致
            // 没传 spaceId，则复用原有图片的 spaceId (这样做也兼容了公共图库）
            if (spaceId == null) {
                if (oldPicture.getSpaceId() != null) {
                    spaceId = oldPicture.getSpaceId();
                }
            } else {
                // 传了 spaceId，必须和原有图片一致
                if (ObjUtil.notEqual(spaceId, oldPicture.getSpaceId())) {
                    throw new BusinessException(ErrorCode.PARAMS_ERROR, "空间 id 不一致");
                }
            }
        }

        // 上传图片，得到信息
        // 按照用户 id 划分目录 == 改为按照空间划分目录 ==>
        String uploadPathPrefix;
        if (spaceId == null) {
            uploadPathPrefix = String.format("public/%s", loginUser.getId());
        } else {
            uploadPathPrefix = String.format("space/%s", spaceId);
        }
        // 根据 inputSource 的类型选择上传方式
        PictureUploadTemplate pictureUploadTemplate = filePictureUpload;
        if (inputSource instanceof String) {
            pictureUploadTemplate = urlPictureUpload;
        }
        UploadPictureResult uploadPictureResult = pictureUploadTemplate.uploadPicture(inputSource, uploadPathPrefix);
        // 构造要入库的图片信息
        //Picture picture = getPicture(loginUser, uploadPictureResult, pictureId);
        Picture picture = new Picture();
        picture.setSpaceId(spaceId); //指定空间 id
        picture.setUrl(uploadPictureResult.getUrl());
        picture.setThumbnailUrl(uploadPictureResult.getThumbnailUrl());
        String picName = uploadPictureResult.getPicName();
        // 如果请求中有名称，则使用请求中的，否则使用上传的图片名称
        if (pictureUploadRequest != null && StrUtil.isNotBlank(pictureUploadRequest.getPicName())) {
            picName = pictureUploadRequest.getPicName();
        }
        picture.setName(picName);
        picture.setPicSize(uploadPictureResult.getPicSize());
        picture.setPicWidth(uploadPictureResult.getPicWidth());
        picture.setPicHeight(uploadPictureResult.getPicHeight());
        picture.setPicScale(uploadPictureResult.getPicScale());
        picture.setPicFormat(uploadPictureResult.getPicFormat());
        picture.setPicColor(ColorTransformUtils.getStandardColor(uploadPictureResult.getPicColor()));
        picture.setUserId(loginUser.getId());
        // 补充审核参数：AI 审核（仅对普通用户上传到公共图库的图片生效）
        boolean autoReviewed = false;
        if (!userService.isAdmin(loginUser) && spaceId == null && moderationEnabled) {
            try {
                String result = aliYunAiApi.moderateImage(picture.getUrl());
                if ("block".equals(result)) {
                    picture.setReviewStatus(PictureReviewStatusEnum.REJECT.getValue());
                    picture.setReviewerId(0L);
                    picture.setReviewMessage("AI审核拒绝：内容违规");
                    picture.setReviewTime(new Date());
                    autoReviewed = true;
                } else if ("pass".equals(result) && moderationAutoPass) {
                    picture.setReviewStatus(PictureReviewStatusEnum.PASS.getValue());
                    picture.setReviewerId(0L);
                    picture.setReviewMessage("AI审核通过");
                    picture.setReviewTime(new Date());
                    autoReviewed = true;
                }
            } catch (Exception e) {
                log.warn("AI 审核调用失败，降级为人工审核: {}", e.getMessage());
            }
        }
        if (!autoReviewed) {
            this.fillReviewParams(picture, loginUser);
        }
        //操作数据库
        // 如果 pictureId 不为空，表示更新，否则是新增
        if (pictureId != null) {
            // 如果是更新，需要补充 id 和编辑时间
            picture.setId(pictureId);
            picture.setEditTime(new Date());
        }
        // 开启事务
        Long finalSpaceId = spaceId;
        transactionTemplate.execute(status -> {
            // 插入数据
            boolean result = this.saveOrUpdate(picture);
            ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR, "图片上传失败");
            if (finalSpaceId != null) {
                // 上传走增量更新；与真实用量若有偏差会在删除或图库分析拉取时由 reconcile 纠偏
                boolean update = spaceService.lambdaUpdate()
                        .eq(Space::getId, finalSpaceId)
                        .setSql("totalSize = totalSize + " + picture.getPicSize())
                        .setSql("totalCount = totalCount + 1")
                        .update();
                ThrowUtils.throwIf(!update, ErrorCode.OPERATION_ERROR, "更新空间使用额度失败");
            }
            return picture;
        });

        // 普通用户上传到公共图库后，通知管理员审核
        if (picture.getReviewStatus() != null && picture.getReviewStatus() == PictureReviewStatusEnum.REVIEWING.getValue()) {
            try {
                notifyService.sendSystemNotify(
                        "SYSTEM",
                        String.valueOf(loginUser.getId()),
                        "ROLE",
                        "admin",
                        "新图片待审核",
                        String.format("用户 %s 上传了「%s」，请及时审核。",
                                loginUser.getUserName(), picture.getName()),
                        "PICTURE",
                        String.valueOf(picture.getId()));
            } catch (Exception e) {
                log.error("Failed to send review notification for picture {}", picture.getId(), e);
            }
        }

        return PictureVO.objToVo(picture);
    }


    /**
     * 获取图片查询条件
     *
     * @param pictureQueryRequest 查询请求参数
     * @return QueryWrapper<Picture> 查询条件包装器
     */
    @Override
    public QueryWrapper<Picture> getQueryWrapper(PictureQueryRequest pictureQueryRequest) {
        QueryWrapper<Picture> queryWrapper = new QueryWrapper<>();
        if (pictureQueryRequest == null) {
            return queryWrapper;
        }
        // 从对象中取值

        Long id = pictureQueryRequest.getId();
        String name = pictureQueryRequest.getName();
        String introduction = pictureQueryRequest.getIntroduction();
        String category = pictureQueryRequest.getCategory();
        List<String> tags = pictureQueryRequest.getTags();
        Long picSize = pictureQueryRequest.getPicSize();
        Integer picWidth = pictureQueryRequest.getPicWidth();
        Integer picHeight = pictureQueryRequest.getPicHeight();
        Double picScale = pictureQueryRequest.getPicScale();
        String picFormat = pictureQueryRequest.getPicFormat();
        String searchText = pictureQueryRequest.getSearchText();
        Long userId = pictureQueryRequest.getUserId();
        Integer reviewStatus = pictureQueryRequest.getReviewStatus();
        String reviewMessage = pictureQueryRequest.getReviewMessage();
        Long reviewerId = pictureQueryRequest.getReviewerId();
        Long spaceId = pictureQueryRequest.getSpaceId();
        Date startEditTime = pictureQueryRequest.getStartEditTime();
        Date endEditTime = pictureQueryRequest.getEndEditTime();
        boolean isNullSpaceId = pictureQueryRequest.isNullSpaceId();
        String sortField = pictureQueryRequest.getSortField();
        String sortOrder = pictureQueryRequest.getSortOrder();

        // 从多字段中搜索
        /**
         * 这段代码用于实现多字段模糊搜索功能。
         * 当 searchText 不为空时，queryWrapper.and 方法会拼接查询条件，使 SQL 查询同时在 name 和 introduction 字段中模糊匹配 searchText。
         * 具体来说，生成的 SQL 片段类似于：(name LIKE '%searchText%' OR introduction LIKE '%searchText%')，用于提升搜索的灵活性。
         */
        if (StrUtil.isNotBlank(searchText)) {
            // 需要拼接查询条件
            queryWrapper.and(qw -> qw.like("name", searchText)
                    .or()
                    .like("introduction", searchText)
            );
        }
        queryWrapper.eq(ObjUtil.isNotEmpty(id), "id", id);
        queryWrapper.eq(ObjUtil.isNotEmpty(userId), "userId", userId);
        queryWrapper.eq(ObjUtil.isNotEmpty(spaceId), "spaceId", spaceId);
        queryWrapper.isNull(isNullSpaceId, "spaceId");
        // 模糊查询
        queryWrapper.like(StrUtil.isNotBlank(name), "name", name);
        queryWrapper.like(StrUtil.isNotBlank(introduction), "introduction", introduction);
        queryWrapper.like(StrUtil.isNotBlank(picFormat), "picFormat", picFormat);
        queryWrapper.like(StrUtil.isNotBlank(reviewMessage), "reviewMessage", reviewMessage);
        queryWrapper.eq(StrUtil.isNotBlank(category), "category", category);
        queryWrapper.eq(ObjUtil.isNotEmpty(picWidth), "picWidth", picWidth);
        queryWrapper.eq(ObjUtil.isNotEmpty(picHeight), "picHeight", picHeight);
        queryWrapper.eq(ObjUtil.isNotEmpty(picSize), "picSize", picSize);
        queryWrapper.eq(ObjUtil.isNotEmpty(picScale), "picScale", picScale);
        queryWrapper.eq(ObjUtil.isNotEmpty(reviewStatus), "reviewStatus", reviewStatus);
        queryWrapper.eq(ObjUtil.isNotEmpty(reviewerId), "reviewerId", reviewerId);
        // 按时间范围查询
        // >= startEditTime
        queryWrapper.ge(ObjUtil.isNotEmpty(startEditTime), "editTime", startEditTime);
        // <= endEditTime
        queryWrapper.lt(ObjUtil.isNotEmpty(endEditTime), "editTime", endEditTime);

        // JSON 数组查询
        //对应SQL: WHERE tags LIKE '%"tag1"%' AND tags LIKE '%"tag2"%'
        if (CollUtil.isNotEmpty(tags)) {
            for (String tag : tags) {
                queryWrapper.like("tags", "\"" + tag + "\"");
            }
        }
        // 排序
        queryWrapper.orderBy(StrUtil.isNotEmpty(sortField), sortOrder.equals("ascend"), sortField);
        return queryWrapper;
    }

    /**
     * 获取图片信息(脱敏处理)
     *
     * @param picture 图片实体
     * @param request 请求
     * @return 脱敏后的图片信息
     */
    // 获取图片详情（优先热点缓存）
    @Override
    public PictureVO getPictureVO(Picture picture, HttpServletRequest request) {
        // 统计访问量
        pictureCacheManager.recordPictureAccess(picture.getId().toString());
        // 优先从热点缓存读取
        PictureVO cachedVO = pictureCacheManager.getPictureWithHotCache(picture.getId().toString());
        PictureVO pictureVO;
        if (cachedVO != null) {
            fillPictureUserInfo(cachedVO);
            pictureVO = cachedVO;
        } else {
            pictureVO = PictureVO.objToVo(picture);
            fillPictureUserInfo(pictureVO);
        }
        // 填充当前用户的互动态（isLiked/isFavorite）
        fillCurrentUserInteraction(java.util.Collections.singletonList(pictureVO), request);
        return pictureVO;
    }

    /**
     * 填充图片作者信息（热点缓存对象可能缺少 user 字段）
     */
    private void fillPictureUserInfo(PictureVO pictureVO) {
        if (pictureVO == null) {
            return;
        }
        UserVO userVO = pictureVO.getUser();
        // user 为空，或者 user 对象存在但没有有效 id，都认为是未补全
        if (userVO != null && userVO.getId() != null && userVO.getId() > 0) {
            return;
        }
        Long userId = pictureVO.getUserId();
        if (userId == null || userId <= 0) {
            return;
        }
        User user = userService.getById(userId);
        pictureVO.setUser(userService.getUserVO(user));
    }


    /**
     * 分页获取图片封装
     */
    @Override
    public Page<PictureVO> getPictureVOPage(Page<Picture> picturePage, HttpServletRequest request) {
        List<Picture> pictureList = picturePage.getRecords();
        Page<PictureVO> pictureVOPage = new Page<>(picturePage.getCurrent(), picturePage.getSize(), picturePage.getTotal());
        if (CollUtil.isEmpty(pictureList)) {
            return pictureVOPage;
        }
        // 对象列表 => 封装对象列表
        List<PictureVO> pictureVOList = pictureList.stream().map(PictureVO::objToVo).collect(Collectors.toList());
        /*
         * 此处做了做了个小优化，不是针对每条数据都查询一次用户，而是先获取到要查询的用户 id 列表，即只发送一次查询用户表的的请求，再将查询到的值设置进图片对象中。
         */
        // 1. 关联查询用户信息
        Set<Long> userIdSet = pictureList.stream().map(Picture::getUserId).collect(Collectors.toSet());
        Map<Long, List<User>> userIdUserListMap = userService.listByIds(userIdSet).stream()
                .collect(Collectors.groupingBy(User::getId));
        // 2. 填充信息
        pictureVOList.forEach(pictureVO -> {
            Long userId = pictureVO.getUserId();
            User user = null;
            if (userIdUserListMap.containsKey(userId)) {
                user = userIdUserListMap.get(userId).get(0);
            }
            pictureVO.setUser(userService.getUserVO(user));
        });
        // 填充当前用户的互动态
        fillCurrentUserInteraction(pictureVOList, request);
        pictureVOPage.setRecords(pictureVOList);
        return pictureVOPage;
    }

    /**
     * 为一批 PictureVO 填充 isLiked / isFavorite（当前登录用户视角）
     * 未登录时静默跳过。
     */
    private void fillCurrentUserInteraction(List<PictureVO> voList, HttpServletRequest request) {
        if (CollUtil.isEmpty(voList) || request == null) {
            return;
        }
        User loginUser;
        try {
            loginUser = userService.getLoginUser(request);
        } catch (Exception ignore) {
            return;
        }
        if (loginUser == null || loginUser.getId() == null) {
            return;
        }
        Set<Long> ids = voList.stream().map(PictureVO::getId)
                .filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return;
        }
        Set<Long> likedIds = likeRecordService.listLikedTargetIds(
                loginUser.getId(), TargetTypeEnum.PICTURE.getValue(), ids);
        Set<Long> favIds = favoriteRecordService.listFavoriteTargetIds(
                loginUser.getId(), TargetTypeEnum.PICTURE.getValue(), ids);
        for (PictureVO vo : voList) {
            vo.setIsLiked(likedIds.contains(vo.getId()));
            vo.setIsFavorite(favIds.contains(vo.getId()));
        }
    }

    /**
     * 校验图片信息
     *
     * @param picture 图片实体
     */
    @Override
    public void validPicture(Picture picture) {
        ThrowUtils.throwIf(picture == null, ErrorCode.PARAMS_ERROR);
        // 从对象中取值
        Long id = picture.getId();
        String url = picture.getUrl();
        String introduction = picture.getIntroduction();
        // 修改数据时，id 不能为空，有参数则校验
        ThrowUtils.throwIf(ObjUtil.isNull(id), ErrorCode.PARAMS_ERROR, "id 不能为空");
        if (StrUtil.isNotBlank(url)) {
            ThrowUtils.throwIf(url.length() > 1024, ErrorCode.PARAMS_ERROR, "url 过长");
        }
        if (StrUtil.isNotBlank(introduction)) {
            ThrowUtils.throwIf(introduction.length() > 800, ErrorCode.PARAMS_ERROR, "简介过长");
        }
    }

    @Override
    public void doPictureReview(PictureReviewRequest pictureReviewRequest, User loginUser) {
        ThrowUtils.throwIf(pictureReviewRequest == null, ErrorCode.PARAMS_ERROR);
        Long id = pictureReviewRequest.getId();
        Integer reviewStatus = pictureReviewRequest.getReviewStatus();
        PictureReviewStatusEnum reviewStatusEnum = PictureReviewStatusEnum.getEnumByValue(reviewStatus);
        if (id == null || reviewStatusEnum == null || PictureReviewStatusEnum.REVIEWING.equals(reviewStatusEnum)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        // 判断是否存在
        Picture oldPicture = this.getById(id);
        ThrowUtils.throwIf(oldPicture == null, ErrorCode.NOT_FOUND_ERROR);
        // 已是该状态
        if (reviewStatus.equals(oldPicture.getReviewStatus())) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "请勿重复审核");
        }
        // 更新审核状态
        // 此处没有直接根据oldPicture更新，而是新建了一个对象，防止误修改其他字段，且效率更高
        // oldPicture中的字段过多，updateById时会将所有字段都更新一遍，而新建对象只会更新指定的字段
        Picture updatePicture = new Picture();
        BeanUtils.copyProperties(pictureReviewRequest, updatePicture);
        updatePicture.setReviewerId(loginUser.getId());
        updatePicture.setReviewTime(new Date());
        // 操作数据库
        boolean result = this.updateById(updatePicture);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);

        // 通知图片上传者审核结果
        try {
            Long ownerId = oldPicture.getUserId();
            if (ownerId != null) {
                String title;
                String content;
                if (reviewStatus.equals(PictureReviewStatusEnum.PASS.getValue())) {
                    title = "图片审核通过";
                    content = String.format("您的图片「%s」已通过审核，现已公开展示。", oldPicture.getName());
                } else {
                    title = "图片未通过审核";
                    String reason = StrUtil.isNotBlank(pictureReviewRequest.getReviewMessage())
                            ? "，原因：" + pictureReviewRequest.getReviewMessage() : "";
                    content = String.format("您的图片「%s」未通过审核%s。", oldPicture.getName(), reason);
                }
                notifyService.sendSystemNotify(
                        "SYSTEM",
                        String.valueOf(loginUser.getId()),
                        "SPECIFIC_USER",
                        String.valueOf(ownerId),
                        title, content,
                        "PICTURE",
                        String.valueOf(oldPicture.getId()));
            }
        } catch (Exception e) {
            log.error("Failed to send review result notification for picture {}", id, e);
        }
    }

    /**
     * 填充审核参数
     *
     * @param picture   图片实体
     * @param loginUser 已登录用户
     */
    @Override
    public void fillReviewParams(Picture picture, User loginUser) {
        if (userService.isAdmin(loginUser)) {
            // 管理员自动过审
            picture.setReviewStatus(PictureReviewStatusEnum.PASS.getValue());
            picture.setReviewerId(loginUser.getId());
            picture.setReviewMessage("管理员自动过审");
            picture.setReviewTime(new Date());
        } else if (picture.getSpaceId() != null) {
            // 空间内图片由空间成员自行管理，无需审核
            picture.setReviewStatus(PictureReviewStatusEnum.PASS.getValue());
            picture.setReviewMessage("空间图片自动过审");
            picture.setReviewTime(new Date());
        } else {
            // 非管理员上传到公共图库，需要审核
            picture.setReviewStatus(PictureReviewStatusEnum.REVIEWING.getValue());
        }
    }


    /**
     * 从必应图片异步页解析候选图片 URL（不下载）
     */
    private List<String> parseBingImageUrls(String searchText, int maxUrls) {
        String fetchUrl = String.format("https://cn.bing.com/images/async?q=%s&mmasync=1", searchText);
        Document document;
        try {
            document = Jsoup.connect(fetchUrl).get();
        } catch (IOException e) {
            log.error("获取页面失败", e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "获取页面失败");
        }
        Element div = document.getElementsByClass("dgControl").first();
        if (ObjUtil.isNull(div)) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "获取元素失败");
        }
        Elements imgElementList = div.select("img.mimg");
        List<String> urls = new ArrayList<>();
        for (Element imgElement : imgElementList) {
            if (urls.size() >= maxUrls) {
                break;
            }
            String fileUrl = imgElement.attr("src");
            if (StrUtil.isBlank(fileUrl)) {
                continue;
            }
            int questionMarkIndex = fileUrl.indexOf("?");
            if (questionMarkIndex > -1) {
                fileUrl = fileUrl.substring(0, questionMarkIndex);
            }
            urls.add(fileUrl);
        }
        return urls;
    }

    @Override
    public List<PictureBatchFetchCandidateVO> previewBatchFetch(PictureBatchFetchPreviewRequest request) {
        ThrowUtils.throwIf(request == null, ErrorCode.PARAMS_ERROR);
        String searchText = request.getSearchText();
        ThrowUtils.throwIf(StrUtil.isBlank(searchText), ErrorCode.PARAMS_ERROR, "关键词不能为空");
        int count = request.getCount() != null ? request.getCount() : 20;
        ThrowUtils.throwIf(count < 1 || count > 30, ErrorCode.PARAMS_ERROR, "候选数量应在 1～30 之间");
        List<String> urls = parseBingImageUrls(searchText, count);
        List<PictureBatchFetchCandidateVO> list = new ArrayList<>();
        for (int i = 0; i < urls.size(); i++) {
            PictureBatchFetchCandidateVO vo = new PictureBatchFetchCandidateVO();
            vo.setIndex(i + 1);
            vo.setFileUrl(urls.get(i));
            list.add(vo);
        }
        return list;
    }

    @Override
    public Integer uploadPictureByBatch(PictureUploadByBatchRequest pictureUploadByBatchRequest, User loginUser) {
        String searchText = pictureUploadByBatchRequest.getSearchText();
        // 格式化数量
        Integer count = pictureUploadByBatchRequest.getCount();
        ThrowUtils.throwIf(count > 30, ErrorCode.PARAMS_ERROR, "最多 30 条");
        String namePrefix = pictureUploadByBatchRequest.getNamePrefix();
        // 名称前缀默认使用搜索关键词
        if (StrUtil.isBlank(namePrefix)) {
            namePrefix = searchText;
        }
        // 多解析一些 URL，部分链接上传会失败
        List<String> candidateUrls = parseBingImageUrls(searchText, 120);
        int uploadCount = 0;

        for (String fileUrl : candidateUrls) {
            PictureUploadRequest pictureUploadRequest = new PictureUploadRequest();
            pictureUploadRequest.setFileUrl(fileUrl);
            pictureUploadRequest.setPicName(namePrefix + (uploadCount + 1));
            try {
                PictureVO pictureVO = this.uploadPicture(fileUrl, pictureUploadRequest, loginUser);
                log.info("图片上传成功, id = {}", pictureVO.getId());
                uploadCount++;
            } catch (Exception e) {
                log.error("图片上传失败", e);
                continue;
            }
            if (uploadCount >= count) {
                break;
            }
        }
        return uploadCount;
    }

    @Override
    public Page<PictureVO> listPictureVOByPageWithCache(PictureQueryRequest pictureQueryRequest, HttpServletRequest request) {
        long current = pictureQueryRequest.getCurrent();
        long size = pictureQueryRequest.getPageSize();
        ThrowUtils.throwIf(size > 20, ErrorCode.PARAMS_ERROR);
        pictureQueryRequest.setReviewStatus(PictureReviewStatusEnum.PASS.getValue());

        String cacheKey = pictureCacheManager.buildCacheKey(pictureQueryRequest);

        Page<PictureVO> cachedPage = pictureCacheManager.getPageFromCache(cacheKey);
        if (cachedPage != null) {
            return cachedPage;
        }

        // 查询数据库
        Page<Picture> picturePage = this.page(new Page<>(current, size), this.getQueryWrapper(pictureQueryRequest));
        Page<PictureVO> pictureVOPage = this.getPictureVOPage(picturePage, request);

        // 更新缓存
        pictureCacheManager.putPageToCache(cacheKey, pictureVOPage);

        return pictureVOPage;
    }

    /**
     * 清理图片文件（异步）
     *
     * @param oldPicture 旧图片信息
     */
    @Async
    @Override
    public void clearPictureFile(Picture oldPicture) {
        // 判断该图片是否被多条记录使用
        String pictureUrl = oldPicture.getUrl();
        long count = this.lambdaQuery()
                .eq(Picture::getUrl, pictureUrl)
                .count();
        // 有不止一条记录用到了该图片，不清理
        if (count > 1) {
            return;
        }
        // FIXME 注意，这里的 url 包含了域名，实际上只要传 key 值（存储路径）就够了
        cosManager.deleteObject(pictureUrl);
        // 清理缩略图
        String thumbnailUrl = oldPicture.getThumbnailUrl();
        if (StrUtil.isNotBlank(thumbnailUrl)) {
            cosManager.deleteObject(thumbnailUrl);
        }
    }

    @Override
    public void deletePicture(long pictureId, User loginUser) {
        ThrowUtils.throwIf(pictureId <= 0, ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NO_AUTH_ERROR);
        // 判断是否存在
        Picture oldPicture = this.getById(pictureId);
        ThrowUtils.throwIf(oldPicture == null, ErrorCode.NOT_FOUND_ERROR);
        // 校验权限，已经改为使用注解鉴权
        //checkPictureAuth(loginUser, oldPicture);

        // 开启事务
        transactionTemplate.execute(status -> {
            // 操作数据库
            boolean result = this.removeById(pictureId);
            ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);
            // 释放额度
            Long spaceId = oldPicture.getSpaceId();
            if (spaceId != null) {
                spaceService.reconcileSpaceUsageFromPictures(spaceId);
            }
            return true;
        });

        // 异步清理文件
        this.clearPictureFile(oldPicture);
    }

    @Override
    public void editPicture(PictureEditRequest pictureEditRequest, User loginUser) {
        // 在此处将实体类和 DTO 进行转换
        Picture picture = new Picture();
        BeanUtils.copyProperties(pictureEditRequest, picture);
        // 注意将 list 转为 string
        picture.setTags(JSONUtil.toJsonStr(pictureEditRequest.getTags()));
        // 设置编辑时间
        picture.setEditTime(new Date());
        // 数据校验
        this.validPicture(picture);
        // 判断是否存在
        long id = pictureEditRequest.getId();
        Picture oldPicture = this.getById(id);
        ThrowUtils.throwIf(oldPicture == null, ErrorCode.NOT_FOUND_ERROR);
        // 校验权限，已经改为使用注解鉴权
        //checkPictureAuth(loginUser, oldPicture);
        // 编辑元数据不改变审核状态，保留原有审核信息
        picture.setReviewStatus(oldPicture.getReviewStatus());
        picture.setReviewerId(oldPicture.getReviewerId());
        picture.setReviewMessage(oldPicture.getReviewMessage());
        picture.setReviewTime(oldPicture.getReviewTime());
        // 操作数据库
        boolean result = this.updateById(picture);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);
    }


    @Override
    public void checkPictureAuth(User loginUser, Picture picture) {
        Long spaceId = picture.getSpaceId();
        Long loginUserId = loginUser.getId();
        if (spaceId == null) {
            // 公共图库，仅本人或管理员可操作
            if (!picture.getUserId().equals(loginUser.getId()) && !userService.isAdmin(loginUser)) {
                throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
            }
        } else {
            // 私有空间，仅空间管理员（即本人）可操作【系统管理员也不能操作】
            if (!picture.getUserId().equals(loginUserId)) {
                throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
            }
        }
    }

    @Override
    public List<PictureVO> searchPictureByColor(Long spaceId, String picColor, User loginUser) {
        // 1. 校验参数
        ThrowUtils.throwIf(spaceId == null || StrUtil.isBlank(picColor), ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NO_AUTH_ERROR);
        // 2. 校验空间权限
        Space space = spaceService.getById(spaceId);
        ThrowUtils.throwIf(space == null, ErrorCode.NOT_FOUND_ERROR, "空间不存在");
//        if (!loginUser.getId().equals(space.getUserId())) {
//            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "没有空间访问权限");
//        }
        // 3. 查询该空间下所有图片（必须有主色调）
        List<Picture> pictureList = this.lambdaQuery()
                .eq(Picture::getSpaceId, spaceId)
                .isNotNull(Picture::getPicColor)
                .list();
        // 如果没有图片，直接返回空列表
        if (CollUtil.isEmpty(pictureList)) {
            return Collections.emptyList();
        }
        // 将目标颜色转为 Color 对象【避免在循环中多次转换】
        Color targetColor = Color.decode(picColor);
        // 4. 计算相似度，先按阈值过滤，再按相似度排序
        List<Picture> matchedPictures = pictureList.stream()
                .filter(picture -> StrUtil.isNotBlank(picture.getPicColor()))
                .map(picture -> {
                    double similarity = ColorSimilarUtils.calculateSimilarity(targetColor, Color.decode(picture.getPicColor()));
                    // 用临时 map 封装相似度，避免重复计算
                    Map<String, Object> temp = new HashMap<>();
                    temp.put("picture", picture);
                    temp.put("similarity", similarity);
                    return temp;
                })
                .filter(temp -> (double) temp.get("similarity") >= COLOR_SEARCH_SIMILARITY_THRESHOLD)
                .sorted((a, b) -> Double.compare((double) b.get("similarity"), (double) a.get("similarity")))
                .limit(12)
                .map(temp -> (Picture) temp.get("picture"))
                .collect(Collectors.toList());

        // 转换为 PictureVO
        return matchedPictures.stream()
                .map(PictureVO::objToVo)
                .collect(Collectors.toList());
    }

    @Override
    public void editPictureByBatch(PictureEditByBatchRequest pictureEditByBatchRequest, User loginUser) {
        //1. 获取和校验参数
        List<Long> pictureIdList = pictureEditByBatchRequest.getPictureIdList();
        Long spaceId = pictureEditByBatchRequest.getSpaceId();
        String category = pictureEditByBatchRequest.getCategory();
        List<String> tags = pictureEditByBatchRequest.getTags();
        // 校验参数
        ThrowUtils.throwIf(spaceId == null || CollUtil.isEmpty(pictureIdList), ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NO_AUTH_ERROR);
        //2. 校验空间权限
        Space space = spaceService.getById(spaceId);
        ThrowUtils.throwIf(space == null, ErrorCode.NOT_FOUND_ERROR, "空间不存在");
//        if (!loginUser.getId().equals(space.getUserId())) {
//            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "没有空间访问权限");
//        }

        // 3. 查询指定图片，仅选择需要的字段
        List<Picture> pictureList = this.lambdaQuery()
                .select(Picture::getId, Picture::getSpaceId)
                .eq(Picture::getSpaceId, spaceId)
                .in(Picture::getId, pictureIdList)
                .list();

        if (pictureList.isEmpty()) {
            return;
        }
        // 4. 更新分类和标签
        pictureList.forEach(picture -> {
            if (StrUtil.isNotBlank(category)) {
                picture.setCategory(category);
            }
            if (CollUtil.isNotEmpty(tags)) {
                picture.setTags(JSONUtil.toJsonStr(tags));
            }
        });
        // 5. 批量重命名
        // 批量重命名
        String nameRule = pictureEditByBatchRequest.getNameRule();
        fillPictureWithNameRule(pictureList, nameRule);

        // 6. 批量更新
        boolean result = this.updateBatchById(pictureList);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);
    }
    
    @Override
    public CreateOutPaintingTaskResponse createPictureOutPaintingTask(CreatePictureOutPaintingTaskRequest createPictureOutPaintingTaskRequest, User loginUser) {
        ThrowUtils.throwIf(createPictureOutPaintingTaskRequest == null, ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NO_AUTH_ERROR);
        
        // 检查限流
        boolean pass = rateLimitManager.checkOutPaintingRateLimit(loginUser.getId());
        if (!pass) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "任务提交过于频繁，请稍后再试（每分钟最多3次）");
        }
        
        // 获取图片信息
        Long pictureId = createPictureOutPaintingTaskRequest.getPictureId();
        Picture picture = Optional.ofNullable(this.getById(pictureId))
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND_ERROR));
        // 校验权限，已经改为使用注解鉴权
        //checkPictureAuth(loginUser, picture);
        
        // 图片校验
        validatePictureForOutPainting(picture);
        
        // 构造请求参数
        CreateOutPaintingTaskRequest taskRequest = new CreateOutPaintingTaskRequest();
        // 先复制属性，再设置input对象
        BeanUtil.copyProperties(createPictureOutPaintingTaskRequest, taskRequest);
        // 确保input对象存在并设置imageUrl
        if (taskRequest.getInput() == null) {
            taskRequest.setInput(new CreateOutPaintingTaskRequest.Input());
        }
        taskRequest.getInput().setImageUrl(picture.getUrl());
        // 检查扩图参数，确保至少有一个方向的扩展像素大于0
        CreateOutPaintingTaskRequest.Parameters params = taskRequest.getParameters();
        if (params == null) {
            params = new CreateOutPaintingTaskRequest.Parameters();
            taskRequest.setParameters(params);
        }
        boolean hasExtension = (params.getTopOffset() != null && params.getTopOffset() > 0) ||
                              (params.getBottomOffset() != null && params.getBottomOffset() > 0) ||
                              (params.getLeftOffset() != null && params.getLeftOffset() > 0) ||
                              (params.getRightOffset() != null && params.getRightOffset() > 0) ||
                              (params.getXScale() != null && params.getXScale() > 1.0) ||
                              (params.getYScale() != null && params.getYScale() > 1.0);
        if (!hasExtension) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "至少需要设置一个方向的扩图像素数大于0或扩展比例大于1.0");
        }
        
        // 创建任务
        CreateOutPaintingTaskResponse response = aliYunAiApi.createOutPaintingTask(taskRequest);
    
        // 记录提交时间，用于 get_task 时强制超时失败判定
        if (response != null && response.getOutput() != null && StrUtil.isNotBlank(response.getOutput().getTaskId())) {
            aiTaskTimeoutManager.recordOutPaintingTaskSubmitTime(response.getOutput().getTaskId(), System.currentTimeMillis());
        }
        return response;
    }
    
    /**
     * 校验图片是否符合扩图要求
     * @param picture 图片实体
     */
    private void validatePictureForOutPainting(Picture picture) {
    // 校验图片格式
    String picFormat = picture.getPicFormat();
    if (picFormat == null) {
        throw new BusinessException(ErrorCode.PARAMS_ERROR, "图片格式未知");
    }
    List<String> supportedFormats = Arrays.asList("JPG", "JPEG", "PNG", "HEIF", "WEBP");
    if (!supportedFormats.contains(picFormat.toUpperCase())) {
        throw new BusinessException(ErrorCode.PARAMS_ERROR, "不支持的图片格式，仅支持JPG、JPEG、PNG、HEIF、WEBP");
    }
    
    // 校验图片大小（不超过10MB）
    Long picSize = picture.getPicSize();
    if (picSize != null && picSize > 10 * 1024 * 1024) {
        throw new BusinessException(ErrorCode.PARAMS_ERROR, "图片大小不能超过10MB");
    }
    
    // 校验图片分辨率
    Integer picWidth = picture.getPicWidth();
    Integer picHeight = picture.getPicHeight();
    if (picWidth == null || picHeight == null) {
        throw new BusinessException(ErrorCode.PARAMS_ERROR, "图片分辨率信息缺失");
    }
    
    // 校验单边长度
    if (picWidth < 512 || picWidth > 4096 || picHeight < 512 || picHeight > 4096) {
        throw new BusinessException(ErrorCode.PARAMS_ERROR, "图片单边长度必须在512-4096像素之间");
    }
    
    // 校验整体分辨率
    if (picWidth * picHeight < 512 * 512 || picWidth * picHeight > 4096 * 4096) {
        throw new BusinessException(ErrorCode.PARAMS_ERROR, "图片分辨率必须在512×512到4096×4096之间");
    }
    }


    /**
     * nameRule 格式：图片{序号}
     *
     * @param pictureList 图片列表
     * @param nameRule   命名规则
     */
    private void fillPictureWithNameRule(List<Picture> pictureList, String nameRule) {
        if (CollUtil.isEmpty(pictureList) || StrUtil.isBlank(nameRule)) {
            return;
        }
        long count = 1;
        try {
            for (Picture picture : pictureList) {
                String pictureName = nameRule.replaceAll("\\{序号}", String.valueOf(count++));
                picture.setName(pictureName);
            }
        } catch (Exception e) {
            log.error("名称解析错误", e);
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "名称解析错误");
        }
    }

}








