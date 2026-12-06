package com.xcw.picturebackend.mapper;

import com.xcw.picturebackend.model.entity.User;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
* @author 20339
* @description 针对表【user(用户)】的数据库操作Mapper
* @createDate 2025-07-15 19:11:18
* @Entity com.xcw.picturebackend.model.entity.User
*/
public interface UserMapper extends BaseMapper<User> {

    /**
     * 锁住用户行，用于会员开通时叠加到期时间。
     * 必须在事务内调用。
     */
    @Select("SELECT * FROM `user` WHERE id = #{id} AND isDelete = 0 FOR UPDATE")
    User selectByIdForUpdate(@Param("id") Long id);
}





