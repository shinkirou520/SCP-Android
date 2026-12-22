package info.free.scp.service

import info.free.scp.bean.ApiBean
import info.free.scp.bean.FeedIndexModel
import info.free.scp.bean.FeedModel
import retrofit2.http.GET
import retrofit2.http.Path

interface ApiService {
    @GET("/latest_index/")
    suspend fun getLatestIndex(): FeedIndexModel

    /** [path] 见 [info.free.scp.data.feed.FeedKind]。 */
    @GET("/{path}/{page}")
    suspend fun getFeed(@Path("path") path: String, @Path("page") page: Int): ApiBean.ApiListResponse<FeedModel>

    @GET("/top_rated_goi/") // 带/：不带会 308 跳到 http
    suspend fun getTopRatedGoi(): ApiBean.ApiListResponse<FeedModel>

    @GET("/get_detail/{link}") // 不带/
    suspend fun getDetail(@Path("link") link: String): ApiBean.ApiListResponse<String>

    @GET("/get_scp_tag/{link}") // 不带/
    suspend fun getTag(@Path("link") link: String): ApiBean.ApiListResponse<String>
}
