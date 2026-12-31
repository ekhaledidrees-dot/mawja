<?php
/** فهرس المقالات وأقسامها، باللغتين. */
get_header();
$cat  = mawja_is_topic() ? get_queried_object() : null;
$m    = $cat ? array() : mawja_meta();
$h1   = $cat ? mawja_t( 'مقالات ' . $cat->name, $cat->name . ' articles' ) : ( isset( $m['h1'] ) ? $m['h1'] : mawja_name( 'blog' ) );
$lead = $cat ? $cat->description : ( isset( $m['lead'] ) ? $m['lead'] : '' );
$pic  = $cat ? '' : mawja_cover( mawja_lang() . '-blog', '', true );
global $wp_query;
?>
<div class="<?php echo $pic ? 'has-cover' : 'plain'; ?>">
<div class="wrap head"><div>
	<?php echo mawja_crumbs(); ?>
	<h1><?php echo esc_html( $h1 ); ?></h1>
	<?php if ( $lead ) : ?>
	<p class="lead"><?php echo esc_html( $lead ); ?></p>
	<?php endif; ?>
</div><?php echo $pic; ?></div>
<div class="wrap listing">
	<nav aria-label="<?php echo mawja_t( 'أقسام المقالات', 'Article topics' ); ?>"><ul class="chips">
		<li><a href="<?php echo esc_url( mawja_url( 'blog' ) ); ?>"<?php echo $cat ? '' : ' aria-current="page"'; ?>><?php echo mawja_t( 'الكل', 'All' ); ?></a></li>
		<?php foreach ( get_terms( array( 'taxonomy' => mawja_tax(), 'orderby' => 'count', 'order' => 'DESC', 'hide_empty' => true ) ) as $c ) : ?>
		<li><a href="<?php echo esc_url( get_term_link( $c ) ); ?>"<?php echo $cat && $cat->term_id === $c->term_id ? ' aria-current="page"' : ''; ?>><?php echo esc_html( $c->name ); ?></a></li>
		<?php endforeach; ?>
	</ul></nav>
	<?php
	echo mawja_post_cards( $wp_query->posts, 'h2', true );
	the_posts_pagination(
		array(
			'prev_text'          => mawja_t( 'السابق', 'Previous' ),
			'next_text'          => mawja_t( 'التالي', 'Next' ),
			'screen_reader_text' => mawja_t( 'صفحات المقالات', 'Article pages' ),
			'aria_label'         => mawja_t( 'صفحات المقالات', 'Article pages' ),
		)
	);
	?>
</div>
<div class="wrap end"><?php echo mawja_endbar(); ?></div>
</div>
<?php
get_footer();
