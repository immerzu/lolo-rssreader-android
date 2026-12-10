package de.lolo.rssreader.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class ArticleSearchResult(
    val articleId: Long,
    val feedId: Long,
    val feedTitle: String,
    val feedCustomTitle: String?,
    val articleTitle: String,
    val plainText: String,
    val publishedAt: Long?,
    val isRead: Boolean,
    val isFavorite: Boolean
)

data class ArticleNavigationEntry(
    val id: Long,
    val publishedAt: Long?
)

// Zaehler fuer den virtuellen Favoriten-Feed auf der Startseite.
data class FavoriteCounts(
    val totalArticles: Long,
    val unreadArticles: Long
)

@Dao
interface ArticleDao {
    @Query(
        """
        SELECT * FROM articles
        WHERE feedId = :feedId
        ORDER BY isRead ASC, COALESCE(publishedAt, 0) DESC, id DESC
        """
    )
    fun observeByFeed(feedId: Long): Flow<List<ArticleEntity>>

    // Alle als Favorit markierten Artikel (virtueller Feed "Favoriten").
    @Query(
        """
        SELECT * FROM articles
        WHERE isFavorite = 1
        ORDER BY isRead ASC, COALESCE(publishedAt, 0) DESC, id DESC
        """
    )
    fun observeFavorites(): Flow<List<ArticleEntity>>

    @Query(
        """
        SELECT COUNT(*) AS totalArticles,
               COALESCE(SUM(CASE WHEN isRead = 0 THEN 1 ELSE 0 END), 0) AS unreadArticles
        FROM articles
        WHERE isFavorite = 1
        """
    )
    fun observeFavoriteCounts(): Flow<FavoriteCounts>

    @Query("UPDATE articles SET isRead = 1 WHERE isFavorite = 1")
    suspend fun markAllFavoritesRead(): Int

    @Query(
        """
        SELECT id, publishedAt
        FROM articles
        WHERE isFavorite = 1
        ORDER BY COALESCE(publishedAt, 0) DESC, id DESC
        """
    )
    fun observeFavoritesNavigation(): Flow<List<ArticleNavigationEntry>>

    @Query(
        """
        SELECT id, publishedAt
        FROM articles
        WHERE feedId = :feedId
        ORDER BY COALESCE(publishedAt, 0) DESC, id DESC
        """
    )
    fun observeNavigationByFeed(feedId: Long): Flow<List<ArticleNavigationEntry>>

    @Query("SELECT * FROM articles WHERE id = :articleId LIMIT 1")
    suspend fun getById(articleId: Long): ArticleEntity?

    // Schlanke Listenprojektion ohne contentHtml (Audit RSS-A16). Sortierung und
    // Ungelesen-Filter laufen in SQL; [limit] begrenzt die geladene Seite.
    @Query(
        """
        SELECT id, feedId, title, link, publishedAt, plainText, isRead, isFavorite
        FROM articles
        WHERE feedId = :feedId AND (:unreadOnly = 0 OR isRead = 0)
        ORDER BY
            CASE WHEN :newestFirst THEN COALESCE(publishedAt, 0) END DESC,
            CASE WHEN :newestFirst THEN id END DESC,
            CASE WHEN NOT :newestFirst THEN COALESCE(publishedAt, 0) END ASC,
            CASE WHEN NOT :newestFirst THEN id END ASC
        LIMIT :limit
        """
    )
    fun observeArticleListItems(
        feedId: Long,
        unreadOnly: Boolean,
        newestFirst: Boolean,
        limit: Int
    ): Flow<List<ArticleListItem>>

    // RSS-FIX-004: Einmalige Abfrage derselben Seite, damit die Liste schon vor dem
    // Screen-Aufbau geladen werden kann (Vorladen beim Feed-Klick).
    @Query(
        """
        SELECT id, feedId, title, link, publishedAt, plainText, isRead, isFavorite
        FROM articles
        WHERE feedId = :feedId AND (:unreadOnly = 0 OR isRead = 0)
        ORDER BY
            CASE WHEN :newestFirst THEN COALESCE(publishedAt, 0) END DESC,
            CASE WHEN :newestFirst THEN id END DESC,
            CASE WHEN NOT :newestFirst THEN COALESCE(publishedAt, 0) END ASC,
            CASE WHEN NOT :newestFirst THEN id END ASC
        LIMIT :limit
        """
    )
    suspend fun loadArticleListItems(
        feedId: Long,
        unreadOnly: Boolean,
        newestFirst: Boolean,
        limit: Int
    ): List<ArticleListItem>

    @Query(
        """
        SELECT id, feedId, title, link, publishedAt, plainText, isRead, isFavorite
        FROM articles
        WHERE isFavorite = 1 AND (:unreadOnly = 0 OR isRead = 0)
        ORDER BY
            CASE WHEN :newestFirst THEN COALESCE(publishedAt, 0) END DESC,
            CASE WHEN :newestFirst THEN id END DESC,
            CASE WHEN NOT :newestFirst THEN COALESCE(publishedAt, 0) END ASC,
            CASE WHEN NOT :newestFirst THEN id END ASC
        LIMIT :limit
        """
    )
    suspend fun loadFavoriteListItems(
        unreadOnly: Boolean,
        newestFirst: Boolean,
        limit: Int
    ): List<ArticleListItem>

    @Query(
        """
        SELECT id, feedId, title, link, publishedAt, plainText, isRead, isFavorite
        FROM articles
        WHERE isFavorite = 1 AND (:unreadOnly = 0 OR isRead = 0)
        ORDER BY
            CASE WHEN :newestFirst THEN COALESCE(publishedAt, 0) END DESC,
            CASE WHEN :newestFirst THEN id END DESC,
            CASE WHEN NOT :newestFirst THEN COALESCE(publishedAt, 0) END ASC,
            CASE WHEN NOT :newestFirst THEN id END ASC
        LIMIT :limit
        """
    )
    fun observeFavoriteListItems(
        unreadOnly: Boolean,
        newestFirst: Boolean,
        limit: Int
    ): Flow<List<ArticleListItem>>

    @Query("SELECT COUNT(*) FROM articles WHERE feedId = :feedId AND isRead = 0")
    fun observeUnreadCountByFeed(feedId: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM articles WHERE feedId = :feedId")
    fun observeArticleCountByFeed(feedId: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM articles WHERE isFavorite = 1 AND isRead = 0")
    fun observeFavoriteUnreadCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM articles WHERE isFavorite = 1")
    fun observeFavoriteArticleCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM articles")
    suspend fun countArticles(): Int

    @Query("SELECT COUNT(*) FROM articles WHERE feedId = :feedId")
    suspend fun countByFeed(feedId: Long): Int

    @Query("SELECT * FROM articles WHERE feedId = :feedId AND uniqueKey IN (:uniqueKeys)")
    suspend fun getByFeedAndUniqueKeys(feedId: Long, uniqueKeys: List<String>): List<ArticleEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<ArticleEntity>): List<Long>

    @Update
    suspend fun updateAll(items: List<ArticleEntity>): Int

    @Query("UPDATE articles SET isRead = 1 WHERE id = :articleId")
    suspend fun markRead(articleId: Long)

    @Query("UPDATE articles SET isRead = 0 WHERE id = :articleId")
    suspend fun markUnread(articleId: Long)

    @Query("UPDATE articles SET isFavorite = :isFavorite WHERE id = :articleId")
    suspend fun setFavorite(articleId: Long, isFavorite: Boolean)

    @Query("UPDATE articles SET isRead = 1 WHERE feedId = :feedId")
    suspend fun markAllRead(feedId: Long): Int

    @Query("UPDATE articles SET isRead = 0 WHERE feedId = :feedId")
    suspend fun markAllUnread(feedId: Long): Int

    @Query("UPDATE articles SET isRead = 1")
    suspend fun markAllReadGlobally(): Int

    @Query("UPDATE articles SET isRead = 0")
    suspend fun markAllUnreadGlobally(): Int

    @Query("DELETE FROM articles WHERE isRead = 1 AND isFavorite = 0")
    suspend fun deleteAllRead(): Int

    @Query("DELETE FROM articles WHERE feedId = :feedId AND isRead = 1 AND isFavorite = 0")
    suspend fun deleteReadByFeedId(feedId: Long): Int

    @Query("DELETE FROM articles WHERE isFavorite = 0")
    suspend fun deleteAllNonFavorite(): Int

    @Query("DELETE FROM articles WHERE feedId = :feedId AND isFavorite = 0")
    suspend fun deleteByFeedId(feedId: Long): Int

    // Beim Quellenwechsel bleiben Favoriten erhalten, duerfen aber nicht mit den
    // Unique-Keys der neuen Quelle kollidieren. Der neue Schluessel ist pro Zeile
    // eindeutig; Inhalt und Link bleiben unveraendert (Audit RSS-A03).
    @Query("UPDATE articles SET uniqueKey = 'legacy-' || id WHERE feedId = :feedId AND isFavorite = 1")
    suspend fun rekeyFavoritesForSourceChange(feedId: Long): Int

    @Query(
        """
        SELECT COUNT(*)
        FROM sqlite_master
        WHERE type = 'trigger'
          AND name IN ('articles_fts_ai', 'articles_fts_au', 'articles_fts_ad')
        """
    )
    suspend fun countFtsMaintenanceTriggers(): Int

    @Transaction
    suspend fun syncSearchIndexByFeed(feedId: Long) {
        deleteSearchIndexByFeed(feedId)
        insertSearchIndexByFeed(feedId)
    }

    @Query(
        """
        DELETE FROM articles_fts
        WHERE rowid IN (
            SELECT id
            FROM articles
            WHERE feedId = :feedId
        )
        """
    )
    suspend fun deleteSearchIndexByFeed(feedId: Long)

    @Query(
        """
        INSERT INTO articles_fts(rowid, title, plainText)
        SELECT id, title, plainText
        FROM articles
        WHERE feedId = :feedId
        """
    )
    suspend fun insertSearchIndexByFeed(feedId: Long)

    @Query(
        """
        DELETE FROM articles_fts
        WHERE rowid NOT IN (SELECT id FROM articles)
        """
    )
    suspend fun deleteStaleSearchIndexEntries()

    @Query("SELECT COUNT(*) FROM articles_fts")
    suspend fun countSearchIndexRows(): Int

    @Query(
        """
        SELECT
            articles.id AS articleId,
            articles.feedId AS feedId,
            feeds.title AS feedTitle,
            feeds.customTitle AS feedCustomTitle,
            articles.title AS articleTitle,
            articles.plainText AS plainText,
            articles.publishedAt AS publishedAt,
            articles.isRead AS isRead,
            articles.isFavorite AS isFavorite
        FROM articles
        INNER JOIN feeds ON feeds.id = articles.feedId
        WHERE
            articles.id IN (
                SELECT rowid
                FROM articles_fts
                WHERE articles_fts MATCH :matchQuery
            )
            OR feeds.title LIKE '%' || :query || '%'
            OR COALESCE(feeds.customTitle, '') LIKE '%' || :query || '%'
        ORDER BY COALESCE(articles.publishedAt, 0) DESC, articles.id DESC
        """
    )
    fun searchArticles(query: String, matchQuery: String): Flow<List<ArticleSearchResult>>

    @Query(
        """
        SELECT
            articles.id AS articleId,
            articles.feedId AS feedId,
            feeds.title AS feedTitle,
            feeds.customTitle AS feedCustomTitle,
            articles.title AS articleTitle,
            articles.plainText AS plainText,
            articles.publishedAt AS publishedAt,
            articles.isRead AS isRead,
            articles.isFavorite AS isFavorite
        FROM articles
        INNER JOIN feeds ON feeds.id = articles.feedId
        WHERE
            articles.title LIKE '%' || :query || '%'
            OR articles.plainText LIKE '%' || :query || '%'
            OR feeds.title LIKE '%' || :query || '%'
            OR COALESCE(feeds.customTitle, '') LIKE '%' || :query || '%'
        ORDER BY COALESCE(articles.publishedAt, 0) DESC, articles.id DESC
        """
    )
    fun searchArticlesFallback(query: String): Flow<List<ArticleSearchResult>>
}


